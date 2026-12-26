import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.LongAdder;
import java.util.zip.GZIPInputStream;

// A single foreground launcher operation can own several independent file pools.
final class Transfers extends Engine {
    private static final LongAdder received=new LongAdder();
    static long bytes(){return received.sum();}
    private static final Object gate=new Object();
    private static volatile boolean paused;
    private static final Set<Stream> active=ConcurrentHashMap.newKeySet();
    private static final ScheduledExecutorService watch=Executors.newSingleThreadScheduledExecutor(r->{
        var t=new Thread(r,"MCLG network watchdog");t.setDaemon(true);return t;
    });
    private static final ExecutorService samples=Executors.newFixedThreadPool(4,r->{
        var t=new Thread(r,"MCLG source sample");t.setDaemon(true);return t;
    });
    private static final Semaphore mirrorSlots=new Semaphore(4,true);
    static volatile String activity="";
    static boolean paused(){return paused;}
    static void pause(boolean value){
        synchronized(gate){
            paused=value;
            if(!value)gate.notifyAll();
            else for(Stream stream:active)stream.stop(true);
        }
    }
    static void awaitResume()throws InterruptedException{
        synchronized(gate){while(paused)gate.wait();}
    }
    static String label(String url){
        String host=URI.create(url).getHost();
        if(DownloadSources.HOST.equals(host))return "BMCLAPI";
        if(DownloadSources.MCIM.equals(host))return "MCIM";
        if("cdn.modrinth.com".equals(host))return "Modrinth";
        return host;
    }

    private static final HttpClient mirrorClient=HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL)
        .connectTimeout(Duration.ofSeconds(6)).build();
    private static final HttpClient ranges=HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
        .connectTimeout(Duration.ofSeconds(10)).build();
    private static class ObjectsCDN {
        static final HttpClient[] clients={http,client(),client(),client()};
        static HttpClient client(){return HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(12)).build();}
    }
    private static HttpResponse<InputStream> request(String url,boolean pack,String range,boolean gzip,int seconds,boolean sample,DownloadSources.Route route,int index)throws Exception{
        boolean mcim=DownloadSources.MCIM.equals(URI.create(url).getHost());
        URI uri=pack&&!mcim?Modpacks.source(url,false):URI.create(url);
        for(int n=0;n<=4;n++){
            if(!gzip)awaitResume();
            boolean mirror=!pack&&DownloadSources.HOST.equals(uri.getHost());
            var builder=HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(seconds)).header("User-Agent",USER_AGENT);
            if(range!=null)builder.header("Range","bytes="+range);
            if(gzip)builder.header("Accept-Encoding","gzip");
            HttpClient client=mirror?mirrorClient:range!=null?ranges:http;
            if(range==null&&"resources.download.minecraft.net".equals(uri.getHost()))
                client=ObjectsCDN.clients[url.hashCode()&3];
            var response=client.send(builder.build(),HttpResponse.BodyHandlers.ofInputStream());
            int code=response.statusCode();
            if(code==200||range!=null&&code==206)return response;
            response.body().close();
            if(!(pack||mcim)||!Set.of(301,302,303,307,308).contains(code))throw new IOException("HTTP "+code+" · "+uri.getHost());
            URI next=uri.resolve(response.headers().firstValue("location").orElseThrow(()->new IOException("下载地址缺失")));
            if(mcim){
                String host=next.getHost();
                route.redirected(index,next);
                if(sample&&"cdn.modrinth.com".equals(host))throw new IOException("镜像回源");
                if(!"https".equals(next.getScheme())||next.getUserInfo()!=null||next.getPort()!=-1||host==null||
                    !("cdn.modrinth.com".equals(host)||host.endsWith(".mcimirror.top")||host.endsWith(".pysio.online")))
                    throw new IOException("不支持的镜像跳转");
                uri=next;
            }else uri=Modpacks.source(next.toString(),true);
        }
        throw new IOException("下载重定向过多");
    }
    static InputStream json(String url)throws Exception{
        var r=request(url,false,null,true,22,false,null,0);
        if(!"gzip".equalsIgnoreCase(r.headers().firstValue("Content-Encoding").orElse("")))return r.body();
        try{return new GZIPInputStream(r.body(),32768);}
        catch(IOException e){r.body().close();throw e;}
    }

    // Close stalled bodies even when the reader is blocked inside HttpClient.
    // A pause is independent of retries and never counts as a source failure.
    static final class Stream implements AutoCloseable {
        final HttpResponse<InputStream> response;
        final DownloadSources.Route route;
        final int index;
        final boolean sample,limited;
        volatile boolean suspended,aborted;
        private final long started=System.nanoTime();
        private volatile long last=started;
        Stream(HttpResponse<InputStream> response,DownloadSources.Route route,int index,boolean sample,boolean limited){
            this.response=response;this.route=route;this.index=index;this.sample=sample;this.limited=limited;
            if(!sample)route.opened();
            synchronized(gate){active.add(this);if(paused)stop(true);}
        }
        void stop(boolean suspend){
            if(suspend)suspended=true;
            if(aborted)return;
            aborted=true;
            watch.execute(()->{try{response.body().close();}catch(IOException ignored){}});
        }
        int read(byte[] buffer,int length)throws IOException{
            if(aborted)throw new IOException("已中断当前连接");
            int n=response.body().read(buffer,0,length);
            if(n>0){
                if(!sample){received.add(n);route.received(n);}
                last=System.nanoTime();
            }
            return n;
        }
        void check(long now){
            if(aborted)return;
            if(sample){if(now-started>=TimeUnit.SECONDS.toNanos(4))stop(false);return;}
            if(route.current()!=index){stop(false);return;}
            double idle=(now-last)*1e-9;
            if(route.slow(index,now)){
                activity="慢速切换至 "+label(route.url(route.current()));
                stop(false);
            }else if(idle>=12)stop(false);
        }
        public void close()throws IOException{
            active.remove(this);
            if(!sample)route.closed();
            try{response.body().close();}finally{if(limited)mirrorSlots.release();}
        }
    }
    static {
        watch.scheduleAtFixedRate(()->{
            long now=System.nanoTime();
            for(Stream stream:active)stream.check(now);
        },300,300,TimeUnit.MILLISECONDS);
    }
    static Stream open(DownloadSources.Route route,int index,boolean pack,String range,boolean sample)throws Exception{
        awaitResume();
        String url=route.url(index);
        boolean limited=DownloadSources.MCIM.equals(URI.create(url).getHost());
        if(limited)mirrorSlots.acquire();
        try{
            int timeout=sample?4:route.count()>1?8:18;
            return new Stream(request(url,pack,range,false,timeout,sample,route,index),route,index,sample,limited);
        }catch(Exception ex){if(limited)mirrorSlots.release();throw ex;}
    }
    private static int sample(DownloadSources.Route route,int index,boolean pack,int length)throws Exception{
        try(var in=open(route,index,pack,"0-"+(length-1),true)){
            var r=in.response;
            // A mirror miss that redirects back to the original CDN isn't a second source.
            if(index!=0&&r.uri().toString().equals(route.url(0)))return -1;
            if(r.statusCode()==206&&!r.headers().firstValue("Content-Range").orElse("").startsWith("bytes 0-"+(length-1)+"/"))return -1;
            byte[] data=new byte[length];
            for(int left=length;left>0;){
                int n=in.read(data,left);
                if(n<0)return -1;
                left-=n;
            }
            return index;
        }
    }
    // Race equal samples including handshake latency. Only one file per host
    // group starts a race; parallel jobs use the cached ranking as soon as ready.
    static void measure(DownloadSources.Route route,boolean pack,long size)throws Exception{
        if(size==0||!route.sampling())return;
        int winner=-1;
        var jobs=new ArrayList<Future<Integer>>();
        try{
            activity="正在测速";
            int length=size<0?32768:(int)Math.min(32768,size);
            var done=new ExecutorCompletionService<Integer>(samples);
            for(int i=0;i<Math.min(route.count(),4);i++){
                int index=i;
                jobs.add(done.submit(()->sample(route,index,pack,length)));
            }
            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(4);
            for(int i=0;i<jobs.size();i++){
                var f=done.poll(deadline-System.nanoTime(),TimeUnit.NANOSECONDS);
                if(f==null)break;
                try{winner=f.get();if(winner>=0)break;}catch(ExecutionException ignored){}
            }
        }finally{
            for(var job:jobs)job.cancel(true);
            route.sampled(winner);
        }
    }
    static void download(FileTask file,Path tmp,boolean pack,List<String> alternatives)throws Exception{
        var route=DownloadSources.route(file,pack,alternatives);
        DownloadProgress.plan(file.hash(),file.size());
        measure(route,pack,file.size());
        Resumable.download(file,tmp,route,pack);
    }
}
