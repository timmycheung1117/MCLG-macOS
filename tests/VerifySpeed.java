import com.google.gson.*;
import com.sun.net.httpserver.HttpServer;
import java.io.*;
import java.net.InetSocketAddress;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

// Same fixture runs against the previous JAR and this release, without a game or account.
class VerifySpeed {
    static String digest(byte[] data)throws Exception{
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(data));
    }
    static JsonObject put(String path,byte[] bytes)throws Exception{
        Path p=Engine.cache.resolve(path); Files.createDirectories(p.getParent());Files.write(p,bytes);
        var o=new JsonObject();o.addProperty("path",path);o.addProperty("sha1",digest(bytes));
        o.addProperty("url","http://127.0.0.1:1/not-needed");return o;
    }
    static Versions.Profile fixture()throws Exception{
        var data=new JsonObject();var objects=new JsonObject();var idx=new JsonObject();idx.add("objects",objects);
        for(int i=0;i<2500;i++){
            var bytes=("asset-"+i).getBytes();var h=digest(bytes);var obj=new JsonObject();obj.addProperty("hash",h);
            objects.add("object"+i,obj);put("assets/objects/"+h.substring(0,2)+"/"+h,bytes);
        }
        objects.add("duplicate",objects.get("object0"));
        var index=put("assets/indexes/42.json",idx.toString().getBytes());index.addProperty("id","42");
        data.add("assetIndex",index);data.addProperty("mainClass","Fixture");data.addProperty("id","26.1");
        var dl=new JsonObject();dl.add("client",put("client.jar",new byte[40*1024*1024]));data.add("downloads",dl);
        var libs=new JsonArray();data.add("libraries",libs);
        var bytes=new byte[1024*1024];
        for(int i=0;i<64;i++){
            var entry=new JsonObject();entry.addProperty("name","sample:lib"+i+":1");
            var downloads=new JsonObject();String name="lib-"+i+".jar";
            var d=put("libraries/"+name,bytes);d.addProperty("path",name);downloads.add("artifact",d);
            entry.add("downloads",downloads);libs.add(entry);
        }
        return new Versions.Profile("26.1","fixture",data,Loaders.empty(data));
    }
    interface Run {void exec()throws Exception;}
    static void measure(String label, Run op)throws Exception{
        long[] times=new long[9];
        for(int i=-2;i<times.length;i++){
            long a=System.nanoTime();op.exec();if(i>=0)times[i]=(System.nanoTime()-a)/1000;
        }
        Arrays.sort(times);
        System.out.printf("%s median %.2f ms; samples (us) %s%n",label,times[4]/1000.0,Arrays.toString(times));
    }
    static void test()throws Exception{
        var p=fixture();
        measure("cached prepare",()->{
            var args=Engine.prepare(p,s->{});
            if(!args.contains("Fixture")||args.get(args.indexOf("-cp")+1).split(":").length!=65)throw new AssertionError("classpath");
        });
        byte[] bytes=new byte[16*1024*1024];new Random(25).nextBytes(bytes);var sha=digest(bytes);
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/data",x->{try(x){x.sendResponseHeaders(200,bytes.length);x.getResponseBody().write(bytes);}});
        server.start();
        try{
            var fetch=new Engine.FileTask("fixture.bin","http://127.0.0.1:"+server.getAddress().getPort()+"/data",sha);
            measure("loopback 16 MiB",()->{Files.deleteIfExists(fetch.target());fetch.fetch();});
            if(!Engine.valid(fetch.target(),sha))throw new AssertionError("download");
            for(String name:List.of("client.jar","libraries/lib-3.jar","assets/indexes/42.json")){
                var custom=Engine.cache.resolve(name);
                var stamp=Files.getLastModifiedTime(custom);
                long count=Files.size(custom);
                var backup=Files.readAllBytes(custom);
                try(var f=new RandomAccessFile(custom.toFile(),"rw")){f.write(1);}
                Files.setLastModifiedTime(custom,stamp);
                if(Files.size(custom)!=count)throw new AssertionError();
                try{Engine.prepare(p,s->{});throw new AssertionError("missed change "+name);}
                catch(java.util.concurrent.ExecutionException|IOException expected){}
                Files.write(custom,backup); Engine.prepare(p,s->{});
            }
            var bad=new Engine.FileTask("bad.bin",fetch.url(),"0".repeat(40));
            try{bad.fetch();throw new AssertionError("bad digest accepted");}catch(IOException expected){}
            if(Files.exists(bad.target()))throw new AssertionError();
            System.out.println("PASS integrity, classpath and cleanup");
        }finally{server.stop(0);}
    }
    public static void main(String[] args)throws Exception{
        var dir=Files.createTempDirectory("mclg-speed");
        System.setProperty("mclg.dir",dir.toString());
        System.setProperty("user.home",dir.toString());
        try{test();}finally{
            try(var files=Files.walk(dir)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}
        }
    }
}
