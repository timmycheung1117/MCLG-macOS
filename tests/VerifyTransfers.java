import com.sun.net.httpserver.HttpServer;
import java.io.*;
import java.net.InetSocketAddress;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.GZIPOutputStream;

// Exercise real HTTP responses using loopback only. No remote downloads or installed games.
class VerifyTransfers {
    static void check(boolean ok){if(!ok)throw new AssertionError();}
    public static void main(String[] args)throws Exception{
        var dir=Files.createTempDirectory("mclg-ranges");
        System.setProperty("mclg.dir",dir.toString());
        System.setProperty("user.home",dir.toString());
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        var pool=Executors.newFixedThreadPool(12);
        var active=new AtomicInteger();
        var peak=new AtomicInteger();
        var plain=new AtomicInteger();
        var retry=new AtomicInteger();
        byte[] payload=new byte[6*1024*1024+77];
        new Random(7).nextBytes(payload);
        var sha=VerifySpeed.digest(payload);
        var sha512=HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-512").digest(payload));
        server.setExecutor(pool);
        server.createContext("/",x->{
            try(x){
                var path=x.getRequestURI().getPath();
                if(path.equals("/meta")){
                    var bytes=new ByteArrayOutputStream();
                    try(var zip=new GZIPOutputStream(bytes)){zip.write("{}".getBytes());}
                    x.getResponseHeaders().set("Content-Encoding","gzip");
                    x.sendResponseHeaders(200,bytes.size());x.getResponseBody().write(bytes.toByteArray());return;
                }
                var range=x.getRequestHeaders().getFirst("Range");
                if(range==null||path.equals("/ignore")){
                    plain.incrementAndGet();
                    x.sendResponseHeaders(200,payload.length);x.getResponseBody().write(payload);return;
                }
                String[] bits=range.substring(6).split("-");
                int from=Integer.parseInt(bits[0]),to=Integer.parseInt(bits[1]);
                if(path.equals("/retry")&&to==payload.length-1&&retry.getAndIncrement()==0){
                    x.sendResponseHeaders(503,-1);return;
                }
                x.getResponseHeaders().set("Content-Range","bytes "+from+"-"+to+"/"+(payload.length+(path.equals("/wrong")?1:0)));
                x.sendResponseHeaders(206,to-from+1);
                peak.accumulateAndGet(active.incrementAndGet(),Math::max);
                try{
                    Thread.sleep(60);
                    x.getResponseBody().write(payload,from,to-from+1);
                }catch(InterruptedException e){Thread.currentThread().interrupt();}
                finally{active.decrementAndGet();}
            }
        });
        server.start();
        String url="http://127.0.0.1:"+server.getAddress().getPort()+"/";
        try{
            for(String path:List.of("split","retry","ignore","wrong")){
                var job=new Engine.FileTask("downloads/"+path,url+path,sha,payload.length);
                check(Arrays.equals(Files.readAllBytes(job.fetch()),payload));
                long before=Transfers.bytes();job.fetch();check(Transfers.bytes()==before);
            }
            check(peak.get()>1&&retry.get()==2&&plain.get()==2);
            var mod=new Engine.FileTask("downloads/sha512",url+"split",sha512,payload.length);
            check(Arrays.equals(Files.readAllBytes(mod.fetch()),payload));
            var corrupt=new Engine.FileTask("downloads/damaged",url+"split","0".repeat(40),payload.length);
            try{corrupt.fetch();throw new AssertionError();}catch(IOException expected){}
            check(!Files.exists(corrupt.target()));
            try(var in=Transfers.json(url+"meta")){check("{}".equals(new String(in.readAllBytes())));}
            System.out.println("PASS parallel ranges, partial retry, ignored/invalid range fallback, gzip, integrity and cache");
        }finally{server.stop(0);pool.shutdownNow();Loaders.cleanup(dir);}
    }
}
