import java.io.*;
import java.net.URI;
import java.nio.file.*;
import java.security.*;
import java.security.spec.*;
import java.util.*;
import java.util.jar.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.nio.file.StandardCopyOption.*;

class Updates extends Engine {
    static final String VERSION="2.8.9";
    static final URI OFFICIAL=URI.create("https://mclg-mac.aloftcord.chatgpt.site/");
    record Offer(URI source,String version,String digest){}
    static Path current()throws Exception{
        return Path.of(MCLG.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toRealPath();
    }
    static URI source(String value)throws Exception{
        if(value.isBlank())return OFFICIAL;
        if(value.startsWith("/"))return Path.of(value).toUri();
        URI u=URI.create(value);
        if(!"https".equals(u.getScheme())||u.getHost()==null||u.getUserInfo()!=null||u.getQuery()!=null||u.getFragment()!=null)
            throw new IOException("请输入 HTTPS 网站目录或本地文件夹的绝对路径");
        return u;
    }
    static byte[] read(URI base,String file,int limit)throws Exception{
        URI uri=URI.create(base.toASCIIString()+(base.toASCIIString().endsWith("/")?"":"/")+file);
        try(var input="file".equals(uri.getScheme())?Files.newInputStream(Path.of(uri)):get(uri.toString()).body()){
            byte[] bytes=input.readNBytes(limit+1);
            if(bytes.length>limit)throw new IOException("更新文件过大");
            return bytes;
        }
    }
    static Offer check(URI base)throws Exception{
        String[] a=new String(read(base,"latest.txt",2048),UTF_8).strip().split("\\R");
        if(a.length!=3||!a[0].matches("[0-9]{1,6}(\\.[0-9]{1,6}){1,2}")||!a[1].matches("[a-f0-9]{64}"))throw new IOException("更新清单无效");
        var sig=Signature.getInstance("Ed25519");
        sig.initVerify(KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(resource("release.pub"))));
        sig.update((a[0]+"\n"+a[1]+"\n").getBytes(UTF_8));
        if(!sig.verify(Base64.getDecoder().decode(a[2])))throw new IOException("更新签名无效");
        return new Offer(base,a[0],a[1]);
    }
    static String localNotes(){
        try{return new String(resource("changes.txt"),UTF_8).strip();}
        catch(IOException e){return "本地更新日志不可用";}
    }
    static String notes(Offer offer){
        try{
            String raw=new String(read(offer.source(),"notes.txt",32768),UTF_8);
            int split=raw.indexOf('\n');
            String body=raw.substring(split+1);
            var sig=Signature.getInstance("Ed25519");
            sig.initVerify(KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(resource("release.pub"))));
            sig.update(("MCLG notes\n"+offer.version()+"\n"+offer.digest()+"\n"+body).getBytes(UTF_8));
            if(sig.verify(Base64.getDecoder().decode(raw.substring(0,split)))&&body.startsWith("MCLG "+offer.version()+"\n"))
                return body.strip();
        }catch(Exception ignored){}
        return "暂时无法验证更新日志。你可以稍后重试，或继续安装已签名的更新。";
    }
    static boolean newer(String version){
        var a=version.split("\\.");var b=VERSION.split("\\.");
        for(int i=0;i<3;i++){
            int d=(i<a.length?Integer.parseInt(a[i]):0)-(i<b.length?Integer.parseInt(b[i]):0);
            if(d!=0)return d>0;
        }
        return false;
    }
    static void apply(Offer offer,Path target)throws Exception{
        if(!newer(offer.version())||!offer.equals(check(offer.source())))throw new IOException("更新已变动，请重新检查");
        byte[] data;
        var source=offer.source();
        if("file".equals(source.getScheme()))data=read(source,"MCLG.jar",64*1024*1024);
        else{
            var response=get(source.toASCIIString()+(source.toASCIIString().endsWith("/")?"":"/")+"MCLG.jar");
            var progress=DownloadProgress.begin(offer.digest(),response.headers().firstValueAsLong("Content-Length").orElse(-1));
            try(var in=response.body();var buffer=new ByteArrayOutputStream()){
                byte[] chunk=new byte[32768];
                for(int n;(n=in.read(chunk))!=-1;){
                    if(Thread.currentThread().isInterrupted())throw new InterruptedException();
                    if(buffer.size()+n>64*1024*1024)throw new IOException("更新包过大");
                    buffer.write(chunk,0,n);
                    if(progress!=null)progress.current.addAndGet(n);
                }
                data=buffer.toByteArray();
            }finally{DownloadProgress.finish(offer.digest());}
        }
        if(!HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data)).equals(offer.digest()))throw new IOException("更新包校验失败");
        boolean bundle=Boolean.getBoolean("mclg.macBundle");
        Path current=target;
        if(bundle)target=Files.createDirectories(support.resolve("MCLG/mac-updates").resolve(offer.version())).resolve("MCLG.jar");
        Path temp=Files.createTempFile(target.getParent(),".mclg-",".jar");
        try{
            Files.write(temp,data);
            try(var jar=new JarFile(temp.toFile())){
                if(jar.getEntry("MCLG.class")==null||!"MCLG".equals(jar.getManifest().getMainAttributes().getValue("Main-Class")))throw new IOException("无效的启动器");
            }
            byte[] manifest=bundle?read(offer.source(),"latest.txt",2048):null;
            if(bundle&&!new String(manifest,UTF_8).startsWith(offer.version()+"\n"+offer.digest()+"\n"))
                throw new IOException("更新版本已变化");
            DownloadWorker.commit();
            Path backup=target.resolveSibling(target.getFileName()+".bak");
            Files.copy(current,backup,REPLACE_EXISTING);
            Files.move(temp,target,ATOMIC_MOVE,REPLACE_EXISTING);
            if(bundle){
                Path marker=Files.createTempFile(target.getParent(),"manifest-",".tmp");
                try{
                    Files.write(marker,manifest);
                    Files.move(marker,target.resolveSibling("latest.txt"),ATOMIC_MOVE,REPLACE_EXISTING);
                }finally{Files.deleteIfExists(marker);}
            }
        }finally{Files.deleteIfExists(temp);}
    }
}
