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
    static final String VERSION="2.8.11";
    private static final String VERSION_PATTERN="[0-9]{1,6}(\\.[0-9]{1,6}){1,2}";
    private static final int MAX_JAR=64*1024*1024;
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
        if(a.length!=3||!a[0].matches(VERSION_PATTERN)||!a[1].matches("[a-f0-9]{64}"))throw new IOException("更新清单无效");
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
    static boolean newer(String version){return compareVersions(version,VERSION)>0;}
    private static int compareVersions(String left,String right){
        var a=left.split("\\.");var b=right.split("\\.");
        for(int i=0;i<3;i++){
            int d=(i<a.length?Integer.parseInt(a[i]):0)-(i<b.length?Integer.parseInt(b[i]):0);
            if(d!=0)return d;
        }
        return 0;
    }
    private static void checkJar(Path file)throws IOException{
        try(var jar=new JarFile(file.toFile())){
            var manifest=jar.getManifest();
            if(manifest==null||jar.getEntry("MCLG.class")==null||!"MCLG".equals(manifest.getMainAttributes().getValue("Main-Class")))
                throw new IOException("无效的启动器");
        }
    }
    private static void checkDigest(byte[] data,String expected)throws Exception{
        if(!HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data)).equals(expected))
            throw new IOException("更新包校验失败");
    }
    // The entry JAR is the trust anchor. Never use a key or an executable path
    // supplied by a cache entry, and never need network access to start.
    private static Offer verified(Path dir){
        Path jar=dir.resolve("MCLG.jar");
        if(!Files.isDirectory(dir,LinkOption.NOFOLLOW_LINKS)
                ||!Files.isRegularFile(dir.resolve("latest.txt"),LinkOption.NOFOLLOW_LINKS)
                ||!Files.isRegularFile(jar,LinkOption.NOFOLLOW_LINKS))return null;
        try{
            var offer=check(dir.toUri());
            if(!dir.getFileName().toString().equals(offer.version()))return null;
            checkDigest(read(dir.toUri(),"MCLG.jar",MAX_JAR),offer.digest());
            checkJar(jar);
            return offer;
        }catch(Exception invalid){return null;}
    }
    static Path installed(){
        if(Boolean.getBoolean("mclg.macBundle")||!Files.isDirectory(jarUpdates,LinkOption.NOFOLLOW_LINKS))return null;
        try(var dirs=Files.list(jarUpdates)){
            return dirs.map(p->p.getFileName().toString()).filter(v->v.matches(VERSION_PATTERN)&&newer(v))
                .sorted((a,b)->compareVersions(b,a)).map(jarUpdates::resolve)
                .filter(dir->verified(dir)!=null).map(dir->dir.resolve("MCLG.jar")).findFirst().orElse(null);
        }catch(IOException|UncheckedIOException unavailable){return null;}
    }
    static boolean startInstalled(String[] args){
        if(Boolean.getBoolean("mclg.loadedUpdate"))return false;
        Path next=installed();
        if(next==null)return false;
        try{
            updatedLauncher(next,args).start();
            return true;
        }catch(IOException failure){
            System.err.println("无法启动已安装的更新，继续运行当前版本。");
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
        byte[] data=read(site,"MCLG.jar",MAX_JAR,current.digest());
        checkDigest(data,current.digest());
        return new PackageData(data,manifest);
    }
    static void apply(Offer offer,Path current)throws Exception{
        if(!newer(offer.version()))throw new Changed();
        PackageData update;
        try{update=fetch(offer.source(),offer.automatic(),site->download(site,offer));}
        finally{DownloadProgress.finish(offer.digest());}
        // Finder's Recents can keep a file-ID URL. Even an atomic replacement
        // invalidates it. Publish a separate version, never rename the entry JAR.
        Path root=Boolean.getBoolean("mclg.macBundle")?support.resolve("MCLG/mac-updates"):jarUpdates;
        Files.createDirectories(root);
        Path dir=root.resolve(offer.version());
        if(Files.isSymbolicLink(root)||Files.isSymbolicLink(dir))throw new IOException("无效的更新目录");
        Path stage=Files.createTempDirectory(root,".install-");
        Path temp=stage.resolve("MCLG.jar"),backup=stage.resolve("MCLG.jar.bak"),marker=stage.resolve("latest.txt");
        try{
            Files.write(temp,update.jar());
            checkJar(temp);
            Files.write(marker,update.manifest());
            DownloadWorker.commit();
            var existing=verified(dir);
            if(existing!=null){
                if(!existing.digest().equals(offer.digest()))throw new Changed();
                return;
            }
            Files.copy(current,backup);
            if(!Files.exists(dir,LinkOption.NOFOLLOW_LINKS)){
                Files.move(stage,dir,ATOMIC_MOVE);
            }else{
                // Repair an incomplete local install. Only a matching signed
                // manifest and JAR can become eligible for launch.
                if(!Files.isDirectory(dir,LinkOption.NOFOLLOW_LINKS))throw new IOException("无效的更新目录");
                for(Path part:List.of(backup,temp,marker))
                    Files.move(part,dir.resolve(part.getFileName()),ATOMIC_MOVE,REPLACE_EXISTING);
            }
        }finally{
            for(Path p:List.of(temp,backup,marker,stage))Files.deleteIfExists(p);
        }
    }
}
