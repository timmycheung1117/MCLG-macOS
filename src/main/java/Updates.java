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
    static final String VERSION="2.8.10";
    static final URI OFFICIAL=URI.create("https://mclg-mac.aloftcord.chatgpt.site/");
    static final URI MIRROR=URI.create("https://gicp.fun/s/ifbak6/");
    record Offer(URI source,String version,String digest,boolean automatic){}
    private record PackageData(byte[] jar,byte[] manifest){}
    private static final class Changed extends IOException{
        Changed(){super("更新版本已变化，请重新检查");}
    }
    @FunctionalInterface
    private interface Fetch<T>{T read(URI site)throws Exception;}

    // Only the built-in pair can fail over. A confirmed release cannot be renegotiated.
    private static <T> T fetch(URI first,boolean automatic,Fetch<T> task)throws Exception{
        try{return task.read(first);}
        catch(IOException error){
            if(!automatic||error instanceof Changed||Thread.currentThread().isInterrupted())throw error;
            try{return task.read(first.equals(OFFICIAL)?MIRROR:OFFICIAL);}
            catch(IOException retry){retry.addSuppressed(error);throw retry;}
        }
    }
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
        return read(base,file,limit,null);
    }
    private static byte[] read(URI base,String file,int limit,String progressKey)throws Exception{
        if(Thread.currentThread().isInterrupted())throw new InterruptedException();
        URI uri=URI.create(base.toASCIIString()+(base.toASCIIString().endsWith("/")?"":"/")+file);
        boolean local="file".equals(uri.getScheme());
        var connection=local?null:updateConnection(uri,6500,progressKey==null?8000:15000);
        try{
            if(!local&&connection.getResponseCode()!=200)
                throw new IOException("HTTP "+connection.getResponseCode()+" · "+uri.getHost());
            long size=local?Files.size(Path.of(uri)):connection.getContentLengthLong();
            if(size>limit)throw new IOException("更新文件过大");
            var progress=progressKey==null?null:DownloadProgress.begin(progressKey,size);
            try(var input=local?Files.newInputStream(Path.of(uri)):connection.getInputStream()){
                var buffer=new ByteArrayOutputStream();
                byte[] block=new byte[32768];
                for(int n;(n=input.read(block))!=-1;){
                    if(Thread.currentThread().isInterrupted())throw new InterruptedException();
                    if(buffer.size()+n>limit)throw new IOException("更新文件过大");
                    buffer.write(block,0,n);
                    if(progress!=null)progress.current.addAndGet(n);
                }
                if(size>=0&&size!=buffer.size())throw new IOException("更新文件不完整");
                return buffer.toByteArray();
            }
        }finally{if(connection!=null)connection.disconnect();}
    }
    private static void verify(String payload,String encoded)throws Exception{
        var sig=Signature.getInstance("Ed25519");
        sig.initVerify(KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(resource("release.pub"))));
        sig.update(payload.getBytes(UTF_8));
        try{if(sig.verify(Base64.getDecoder().decode(encoded)))return;}
        catch(IllegalArgumentException|SignatureException e){throw new IOException("更新签名无效",e);}
        throw new IOException("更新签名无效");
    }
    private static Offer parse(URI base,byte[] manifest,boolean automatic)throws Exception{
        String[] a=new String(manifest,UTF_8).strip().split("\\R");
        if(a.length!=3||!a[0].matches("[0-9]{1,6}(\\.[0-9]{1,6}){1,2}")||!a[1].matches("[a-f0-9]{64}"))throw new IOException("更新清单无效");
        verify(a[0]+"\n"+a[1]+"\n",a[2]);
        return new Offer(base,a[0],a[1],automatic);
    }
    // Release tooling verifies one specific endpoint, even when it is the official site.
    static Offer check(URI base)throws Exception{
        return parse(base,read(base,"latest.txt",2048),false);
    }
    static Offer checkUpdate(String override)throws Exception{
        if(!override.isBlank())return check(source(override));
        return fetch(OFFICIAL,true,site->parse(site,read(site,"latest.txt",2048),true));
    }
    static String localNotes(){
        try{return new String(resource("changes.txt"),UTF_8).strip();}
        catch(IOException e){return "本地更新日志不可用";}
    }
    static String notes(Offer offer){
        try{
            return fetch(offer.source(),offer.automatic(),site->{
                String raw=new String(read(site,"notes.txt",32768),UTF_8);
                int split=raw.indexOf('\n');
                String body=raw.substring(split+1);
                if(split<1||!body.startsWith("MCLG "+offer.version()+"\n"))throw new IOException("更新日志无效");
                verify("MCLG notes\n"+offer.version()+"\n"+offer.digest()+"\n"+body,raw.substring(0,split));
                return body.strip();
            });
        }catch(InterruptedException e){Thread.currentThread().interrupt();}
        catch(Exception ignored){}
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
    static void applyQueued(String override,boolean mirrorFirst,String version,String digest,Path target)throws Exception{
        boolean automatic=override.isBlank();
        URI first=automatic&&mirrorFirst?MIRROR:source(override);
        apply(new Offer(first,version,digest,automatic),target);
    }
    private static PackageData download(URI site,Offer expected)throws Exception{
        byte[] manifest=read(site,"latest.txt",2048);
        var current=parse(site,manifest,false);
        if(!current.version().equals(expected.version())||!current.digest().equals(expected.digest()))throw new Changed();
        byte[] data=read(site,"MCLG.jar",64*1024*1024,current.digest());
        if(!HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data)).equals(current.digest()))
            throw new IOException("更新包校验失败");
        return new PackageData(data,manifest);
    }
    static void apply(Offer offer,Path target)throws Exception{
        if(!newer(offer.version()))throw new Changed();
        PackageData update;
        try{update=fetch(offer.source(),offer.automatic(),site->download(site,offer));}
        finally{DownloadProgress.finish(offer.digest());}
        // Both downloads and signature checks precede all filesystem changes.
        boolean bundle=Boolean.getBoolean("mclg.macBundle");
        Path current=target;
        if(bundle)target=Files.createDirectories(support.resolve("MCLG/mac-updates").resolve(offer.version())).resolve("MCLG.jar");
        Path temp=Files.createTempFile(target.getParent(),".mclg-",".jar");
        try{
            Files.write(temp,update.jar());
            try(var jar=new JarFile(temp.toFile())){
                if(jar.getEntry("MCLG.class")==null||!"MCLG".equals(jar.getManifest().getMainAttributes().getValue("Main-Class")))throw new IOException("无效的启动器");
            }
            DownloadWorker.commit();
            Path backup=target.resolveSibling(target.getFileName()+".bak");
            Files.copy(current,backup,REPLACE_EXISTING);
            Files.move(temp,target,ATOMIC_MOVE,REPLACE_EXISTING);
            if(bundle){
                Path marker=Files.createTempFile(target.getParent(),"manifest-",".tmp");
                try{
                    Files.write(marker,update.manifest());
                    Files.move(marker,target.resolveSibling("latest.txt"),ATOMIC_MOVE,REPLACE_EXISTING);
                }finally{Files.deleteIfExists(marker);}
            }
        }finally{Files.deleteIfExists(temp);}
    }
}
