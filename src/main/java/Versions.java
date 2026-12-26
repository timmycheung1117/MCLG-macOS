import com.google.gson.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.function.Consumer;
import java.util.concurrent.*;
import static java.nio.charset.StandardCharsets.UTF_8;

class Versions extends Engine {
    static final String FABRIC="https://meta.fabricmc.net/v2/versions/";
    static final String MOJANG="https://piston-meta.mojang.com/mc/game/version_manifest_v2.json";
    static final Path listFile=cache.resolve("releases.json");
    record Release(String id,String date,String url,String sha1){}
    record Profile(String id,String loader,JsonObject vanilla,JsonObject fabric){
        String index(){return s(vanilla.getAsJsonObject("assetIndex"),"id");}
        int major(){return vanilla.has("javaVersion")?vanilla.getAsJsonObject("javaVersion").get("majorVersion").getAsInt():8;}
        String client(){return Modpacks.isPack(id)?"clients/packs/"+Loaders.version(id)+".jar":id.equals("26.1")?"client.jar":"clients/"+id+".jar";}
        Path dir(){return directory(id);}
    }
    static final java.util.regex.Pattern INSTANCE=java.util.regex.Pattern.compile("[0-9]+(\\.[0-9]+){1,2}(-forge|-neoforge|-vanilla)?([+][0-9a-f]{8})?");
    static Path directory(String id){
        if(!INSTANCE.matcher(id).matches())throw new IllegalArgumentException("版本号无效");
        return id.equals("26.1")?home:base.resolve(id);
    }
    static boolean installed(String id){return id.equals("26.1")?Files.isRegularFile(cache.resolve("client.jar")):Files.isRegularFile(directory(id).resolve("installed.json"));}
    static Profile read(String id)throws IOException{
        if(id.equals("26.1"))return new Profile(id,"0.20.1",metadata("game"),metadata("fabric"));
        Profile p=new Gson().fromJson(Files.readString(directory(id).resolve("installed.json")),Profile.class);
        if(!p.id.equals(id)||!s(p.vanilla,"id").equals(Loaders.version(id))||!s(p.fabric,"inheritsFrom").equals(Loaders.version(id)))throw new IOException("版本信息不匹配，请重新下载");
        return p;
    }
    static void select(String id)throws IOException{
        Profile p=read(id);
        Files.createDirectories(p.dir().resolve("game/looks"));
        root=p.dir();game=root.resolve("game");mc=id;active=p;
    }
    static List<String> local()throws IOException{
        var result=new ArrayList<String>();if(installed("26.1"))result.add("26.1");
        if(Files.isDirectory(base))try(var paths=Files.list(base)){
            paths.filter(p->Files.isDirectory(p,LinkOption.NOFOLLOW_LINKS)).map(p->p.getFileName().toString()).filter(id->!id.equals("26.1")&&INSTANCE.matcher(id).matches()&&installed(id)).sorted().forEach(result::add);
        }
        return result;
    }
    static JsonElement json(String url)throws Exception{
        try(var stream=Transfers.json(url)){return JsonParser.parseReader(new InputStreamReader(stream,UTF_8));}
    }
    static void write(Path path,Object value)throws IOException{
        Files.createDirectories(path.getParent());
        var tmp=Files.createTempFile(path.getParent(),"version",".tmp");
        try{Files.writeString(tmp,new Gson().toJson(value));Files.move(tmp,path,StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);}
        finally{Files.deleteIfExists(tmp);}
    }
    static List<Release> releases()throws Exception{
        var result=new ArrayList<Release>();
        for(var item:json(MOJANG).getAsJsonObject().getAsJsonArray("versions")){
            var v=item.getAsJsonObject();String id=s(v,"id");
            if(id.matches("[0-9]+(\\.[0-9]+){1,2}")&&(id.startsWith("1.")?Integer.parseInt(id.split("[.]")[1])>=14:Integer.parseInt(id.split("[.]")[0])>=26)&&"release".equals(s(v,"type")))
                result.add(new Release(id,s(v,"releaseTime").substring(0,10),s(v,"url"),s(v,"sha1")));
        }
        if(result.isEmpty())throw new IOException("未找到正式版，请刷新");
        write(listFile,result);return result;
    }
    static List<Release> saved()throws IOException{
        return Arrays.asList(new Gson().fromJson(Files.readString(listFile),Release[].class));
    }
    static JsonObject vanilla(Release release)throws Exception{
        if(!release.url.startsWith("https://piston-meta.mojang.com/")||!release.sha1.matches("[0-9a-f]{40}"))throw new IOException("无效的版本清单");
        Path file=new FileTask("metadata/"+release.sha1+".json",release.url,release.sha1).fetch();
        var v=JsonParser.parseString(Files.readString(file)).getAsJsonObject();
        if(!s(v,"id").equals(release.id))throw new IOException("游戏版本不匹配");
        return v;
    }
    static boolean replaceLegacy(String n){
        return n.startsWith("org.lwjgl:")||n.startsWith("net.java.dev.jna:")||
            n.startsWith("ca.weblite:java-objc-bridge:")||
            (n.startsWith("org.apache.logging.log4j:")&&!n.contains("slf4j"));
    }
    static void compatibility(JsonObject v)throws Exception{
        // Older vanilla macOS libraries predate native Apple Silicon support.
        var original=v.getAsJsonArray("libraries");
        boolean legacy=false;
        for(var x:original)if(x.getAsJsonObject().has("natives"))legacy=true;
        if(!legacy)return;
        JsonArray merged=new JsonArray();
        for(var x:original){
            String n=s(x.getAsJsonObject(),"name");
            if(!replaceLegacy(n))merged.add(x);
        }
        {
            var source=vanilla(saved().stream().filter(r->r.id.equals("1.19.2")).findFirst().orElseThrow());
            for(var x:source.getAsJsonArray("libraries")){
                String n=s(x.getAsJsonObject(),"name");
                if(replaceLegacy(n))merged.add(x);
            }
        }
        v.add("libraries",merged);
    }
    static String mavenPath(JsonObject lib)throws IOException{
        String[] a=s(lib,"name").split(":");
        if(a.length!=3||!s(lib,"name").matches("[a-zA-Z0-9+._:-]+")||s(lib,"name").contains(".."))throw new IOException("无效的 Fabric 依赖");
        return a[0].replace('.','/')+"/"+a[1]+"/"+a[2]+"/"+a[1]+"-"+a[2]+".jar";
    }
    static Profile resolve(Release release)throws Exception{
        String id=release.id;directory(id);
        if(id.equals("26.1"))return read(id);
        var v=vanilla(release);compatibility(v);
        String loader=null;
        for(var x:json(FABRIC+"loader/"+id).getAsJsonArray()){
            var entry=x.getAsJsonObject().getAsJsonObject("loader");
            if(entry.get("stable").getAsBoolean()){loader=s(entry,"version");break;}
        }
        if(loader==null||!loader.matches("[0-9.]+"))throw new IOException("此版本暂无稳定的 Fabric Loader");
        return fabric(id,loader,v);
    }
    private static final Map<String,JsonObject> pinnedFabric=new ConcurrentHashMap<>();
    static Profile fabric(String id,String loader,JsonObject v)throws Exception{
        String version=Loaders.version(id);
        String key=version+"/"+loader;
        var saved=pinnedFabric.get(key);
        if(saved!=null)return new Profile(id,loader,v,saved.deepCopy());
        var f=json(FABRIC+"loader/"+version+"/"+loader+"/profile/json").getAsJsonObject();
        if(!s(f,"inheritsFrom").equals(version))throw new IOException("Fabric 与游戏版本不匹配");
        var pool=Executors.newFixedThreadPool(6);
        var hashes=new ArrayList<Future<?>>();
        try{
            for(var x:f.getAsJsonArray("libraries")){
                var lib=x.getAsJsonObject();
                if(!s(lib,"url").equals("https://maven.fabricmc.net/"))throw new IOException("未知 Fabric 仓库");
                if(!lib.has("sha1"))hashes.add(pool.submit(()->{
                    try(var stream=get(s(lib,"url")+mavenPath(lib)+".sha1").body()){
                        String hash=new String(stream.readNBytes(128),UTF_8).strip().split("\\s+")[0];
                        if(!hash.matches("[0-9a-fA-F]{40}"))throw new IOException("Fabric 校验值无效");
                        lib.addProperty("sha1",hash);
                    }
                    return null;
                }));
            }
            for(var hash:hashes)hash.get();
        }finally{pool.shutdownNow();}
        pinnedFabric.put(key,f.deepCopy());
        return new Profile(id,loader,v,f);
    }
    static Profile install(Release release,Consumer<String> status)throws Exception{
        status.accept("查找 Fabric Loader · "+release.id);
        Profile p=resolve(release);
        prepare(p,status);
        return p;
    }
    static boolean mac(JsonObject library){
        if(!library.has("rules"))return true;
        boolean allowed=false;
        for(var x:library.getAsJsonArray("rules")){
            var rule=x.getAsJsonObject();var os=rule.getAsJsonObject("os");
            if(os!=null&&os.has("name")&&!"osx".equals(s(os,"name")))continue;
            if(os!=null&&os.has("arch")&&!System.getProperty("os.arch").matches(s(os,"arch")))continue;
            allowed="allow".equals(s(rule,"action"));
        }
        return allowed;
    }
    static String javaFor(int major,String fallback){
        if(major>=25)return fallback;
        int wanted=Math.max(17,major);
        try{
            var p=new ProcessBuilder("/usr/libexec/java_home","-F","-v",Integer.toString(wanted),"-a",System.getProperty("os.arch").equals("aarch64")?"arm64":"x86_64").start();
            var path=new String(p.getInputStream().readAllBytes(),UTF_8).strip();
            if(p.waitFor()==0&&Files.isExecutable(Path.of(path,"bin/java")))return path+"/bin/java";
        }catch(Exception ignored){}
        return fallback;
    }
}
