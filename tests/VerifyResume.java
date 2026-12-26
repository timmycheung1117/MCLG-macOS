import com.sun.net.httpserver.HttpServer;
import java.io.*;
import java.net.InetSocketAddress;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.BooleanSupplier;

// Both sources and the abrupt-exit child run entirely on the loopback interface.
class VerifyResume {
    static void check(boolean ok,String name){if(!ok)throw new AssertionError(name);}
    static void until(BooleanSupplier test)throws Exception{
        for(int i=0;i<250;i++){if(test.getAsBoolean())return;Thread.sleep(40);}
        throw new AssertionError("timed out");
    }
    static Engine.FileTask file(String name,String url,byte[] data)throws Exception{
        return new Engine.FileTask("downloads/"+name,url,VerifySpeed.digest(data),data.length);
    }
    static final class Host implements AutoCloseable {
        final HttpServer server;
        final ExecutorService pool=Executors.newFixedThreadPool(12);
        final List<Long> offsets=new CopyOnWriteArrayList<>();
        final byte[] data;
        volatile int delay;
        volatile boolean ignore,drop;
        final AtomicInteger probes=new AtomicInteger();
        Host(byte[] payload,int speed)throws Exception{
            data=payload;delay=speed;
            server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
            server.setExecutor(pool);
            server.createContext("/",x->{
                try(x){
                    String range=x.getRequestHeaders().getFirst("Range");
                    int start=0,last=data.length-1;
                    boolean sample="bytes=0-32767".equals(range);
                    if(sample)probes.incrementAndGet();
                    if(range!=null&&!ignore){
                        var values=range.substring(6).split("-");
                        start=Integer.parseInt(values[0]);
                        if(values.length==2)last=Integer.parseInt(values[1]);
                        x.getResponseHeaders().set("Content-Range","bytes "+start+"-"+last+"/"+data.length);
                    }
                    if(!sample)offsets.add((long)start);
                    x.sendResponseHeaders(range==null||ignore?200:206,last-start+1);
                    for(int pos=start;pos<=last;pos+=4096){
                        if(delay>0)Thread.sleep(delay);
                        x.getResponseBody().write(data,pos,Math.min(4096,last-pos+1));
                        if(drop&&pos>=32768){drop=false;return;}
                    }
                }catch(InterruptedException e){Thread.currentThread().interrupt();}
            });
            server.start();
        }
        String url(){return "http://127.0.0.1:"+server.getAddress().getPort()+"/file";}
        public void close(){server.stop(0);pool.shutdownNow();}
    }
    public static void main(String[] args)throws Exception{
        if(args.length>0){
            System.setProperty("mclg.dir",args[0]);System.setProperty("user.home",args[0]);
            DownloadProgress.reset(true);
            var job=new Engine.FileTask("downloads/restart",args[1],args[2],Long.parseLong(args[3]));
            Thread t=new Thread(()->{try{job.fetch();}catch(Exception e){throw new RuntimeException(e);}});
            t.start();until(()->DownloadProgress.snapshot().done()>65536);
            Runtime.getRuntime().halt(23);
        }
        Path dir=Files.createTempDirectory("mclg-resume-");
        System.setProperty("mclg.dir",dir.toString());System.setProperty("user.home",dir.toString());
        var executor=Executors.newSingleThreadExecutor();
        byte[] data=new byte[420000];new Random(55).nextBytes(data);
        try(var a=new Host(data,25);var b=new Host(data,2)){
            DownloadProgress.reset(true);
            var urls=List.of(a.url(),b.url());
            var route=new DownloadSources.Route(urls);
            Transfers.measure(route,false,data.length);
            check(route.current()==1&&b.probes.get()==1,"fastest source");
            a.delay=2;b.delay=96;
            var dest=dir.resolve("mix");
            Resumable.download(file("mix",a.url(),data),dest,route,false);
            check(route.current()==0&&a.offsets.stream().anyMatch(n->n>0)&&Arrays.equals(Files.readAllBytes(dest),data),"switch at offset");
            System.out.println("PASS throughput selection, slow source switch at "+a.offsets);
            a.offsets.clear();a.delay=12;DownloadProgress.reset(true);
            var task=file("pause",a.url(),data);
            var future=executor.submit(()->task.fetch());
            until(()->DownloadProgress.snapshot().done()>=32768);
            Transfers.pause(true);
            Thread.sleep(250);
            long stopped=DownloadProgress.snapshot().done();
            Thread.sleep(450);
            check(stopped==DownloadProgress.snapshot().done()&&!future.isDone(),"bytes advanced while paused");
            Transfers.pause(false);
            check(Arrays.equals(Files.readAllBytes(future.get(10,TimeUnit.SECONDS)),data)&&a.offsets.contains(stopped),"resume at saved byte");
            System.out.println("PASS pause / resume at "+stopped);
            a.offsets.clear();a.drop=true;a.delay=1;
            check(Arrays.equals(Files.readAllBytes(file("drop",a.url(),data).fetch()),data)&&a.offsets.stream().anyMatch(n->n>0),"network drop");
            byte[] big=new byte[2200000];new Random(87).nextBytes(big);
            try(var c=new Host(big,19)){
                var restart=file("restart",c.url(),big);
                var child=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","java").toString(),
                    "-cp",System.getProperty("java.class.path"),"VerifyResume",dir.toString(),c.url(),restart.hash(),String.valueOf(big.length))
                    .inheritIO().start();
                check(child.waitFor(25,TimeUnit.SECONDS)&&child.exitValue()==23,"abrupt exit");
                c.offsets.clear();c.delay=1;
                check(Arrays.equals(Files.readAllBytes(restart.fetch()),big),"after process restart");
                check(c.offsets.stream().anyMatch(n->n>0&&n<big.length/6),"persisted ranges");
                System.out.println("PASS forced JVM exit and partial ranges "+c.offsets);
            }
            a.ignore=true;a.delay=0;
            Path partial=Engine.cache.resolve("partial/"+task.hash()+"-"+data.length+".part");
            Files.write(partial,Arrays.copyOf(data,30000));
            check(Arrays.equals(Files.readAllBytes(file("ignore",a.url(),data).fetch()),data),"ignored range on resume");
            a.ignore=false;Files.write(partial,new byte[30000]);
            check(Arrays.equals(Files.readAllBytes(file("repair",a.url(),data).fetch()),data)&&Files.notExists(partial),"bad partial purged");
            System.out.println("PASS interrupted body, ignored Range and corrupted checkpoint");
        }finally{Transfers.pause(false);executor.shutdownNow();Loaders.cleanup(dir);}
    }
}
