import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.util.concurrent.Flow;
import javax.imageio.ImageIO;
import com.google.gson.*;
class VerifyOnlineLook {
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("appearance-test");
        try{
            var dir=Files.createDirectory(root.resolve("looks"));
            var img=new BufferedImage(64,64,BufferedImage.TYPE_INT_ARGB);
            ImageIO.write(img,"png",dir.resolve("skin.png").toFile());
            var a=new Auth.Account("00000000000000000000000000000001","Player","fixture","","");
            Auth.readProfile(a,JsonParser.parseString("""
                {"skins":[{"state":"ACTIVE","url":"test","variant":"SLIM"}],
                "capes":[{"id":"one","alias":"Example","state":"ACTIVE"}]}
                """).getAsJsonObject());
            var wide=OnlineLook.read(root);
            Files.createFile(dir.resolve("slim"));
            var skin=OnlineLook.read(root);
            String stamp=skin.fingerprint()+" test";
            if(!OnlineLook.current(a,skin,stamp)||OnlineLook.current(a,wide,stamp))throw new AssertionError();
            if(OnlineLook.key(a,"26.1").equals(OnlineLook.key(a,"26.1-forge")))throw new AssertionError();
            a.skinUrl="changed";
            if(OnlineLook.current(a,skin,stamp))throw new AssertionError();
            var req=OnlineLook.upload(a,skin);
            if(!req.method().equals("POST")||!req.uri().toString().equals("https://api.minecraftservices.com/minecraft/profile/skins"))throw new AssertionError();
            var out=new ByteArrayOutputStream();
            req.bodyPublisher().orElseThrow().subscribe(new Flow.Subscriber<ByteBuffer>(){
                public void onSubscribe(Flow.Subscription s){s.request(Long.MAX_VALUE);}
                public void onNext(ByteBuffer b){while(b.hasRemaining())out.write(b.get());}
                public void onError(Throwable t){throw new AssertionError(t);}
                public void onComplete(){}
            });
            var bytes=out.toString(java.nio.charset.StandardCharsets.ISO_8859_1);
            if(!bytes.contains("name=\"variant\"\r\n\r\nslim")||!bytes.contains("name=\"file\"")||!bytes.contains("\u0089PNG")||bytes.contains(root.toString()))throw new AssertionError();
            if(!OnlineLook.cape(a,a.capes.get(0)).method().equals("PUT")||!OnlineLook.cape(a,null).method().equals("DELETE"))throw new AssertionError();
            try{OnlineLook.cape(a,new OnlineLook.Cape("not-owned","test",false));throw new AssertionError();}catch(IOException expected){}
            System.out.println("PASS offline requests, models, instance isolation, sync, cape ownership");
        }finally{
            try(var paths=Files.walk(root)){for(var path:paths.sorted(java.util.Comparator.reverseOrder()).toList())Files.delete(path);}
        }
    }
}
