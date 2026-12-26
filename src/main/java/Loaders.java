import com.google.gson.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import java.util.regex.*;
import java.util.zip.ZipFile;
import static java.nio.charset.StandardCharsets.UTF_8;

final class Loaders extends Engine {
    static final String[] TYPES={"fabric","forge","neoforge","vanilla"};
    static final String[] LABELS={"Fabric","Forge","NeoForge","原版"};
    static String type(String id){id=id.split("[+]",2)[0];return id.contains("-")?id.substring(id.indexOf('-')+1):"fabric";}
    static String label(String id){return LABELS[List.of(TYPES).indexOf(type(id))];}
    static String version(String id){return id.split("[-+]",2)[0];}
    static String key(String ver,String type){return ver+("fabric".equals(type)?"":"-"+type);}
    static String display(String id){return version(id)+" · "+label(id)+(Modpacks.isPack(id)?" · "+Modpacks.caption(id):"");}
    static boolean external(String id){return type(id).endsWith("forge");}
    static final String FORGE="https://maven.minecraftforge.net/net/minecraftforge/forge/";
    static final String NEO="https://maven.neoforged.net/releases/net/neoforged/neoforge/";
    static String text(String url)throws Exception{
        try(var in=get(url).body()){return new String(in.readNBytes(4000000),UTF_8).strip();}
    }
    static String prefix(String game){
        String[] a=game.split("[.]");
        return (a[0].equals("1")?"":a[0]+".")+a[1]+"."+(a.length==3?a[2]:"0")+".";
    }
    static String latest(String xml,String game,boolean neo)throws IOException{
        String start=neo?prefix(game):game+"-";
        var m=Pattern.compile("<version>("+Pattern.quote(start)+"[0-9]+(?:[.][0-9]+)*(?:-beta)?)</version>").matcher(xml);
        String best=null;int[] rank=null;
        while(m.find()){
            var candidate=m.group(1);
            int[] n=Arrays.stream(candidate.substring(start.length()).replace("-beta","").split("[.]")).mapToInt(Integer::parseInt).toArray();
            if(best==null||best.endsWith("-beta")&&!candidate.endsWith("-beta")||best.endsWith("-beta")==candidate.endsWith("-beta")&&Arrays.compare(n,rank)>0){best=candidate;rank=n;}
        }
        if(best==null)throw new IOException("该加载器未提供 Minecraft "+game+" 的发行版，请选择其他加载器或游戏版本。");
        return best;
    }
    static JsonObject empty(JsonObject v){
        var f=new JsonObject();f.addProperty("inheritsFrom",s(v,"id"));f.addProperty("mainClass",s(v,"mainClass"));
        f.add("libraries",new JsonArray());var a=new JsonObject();a.add("jvm",new JsonArray());a.add("game",new JsonArray());f.add("arguments",a);return f;
    }
    static Versions.Profile install(Versions.Release release,String kind,String javaBin,Consumer<String> status)throws Exception{
        if(!List.of(TYPES).contains(kind))throw new IOException("加载器无效");
        String id=key(release.id(),kind);
        Path lockPath=Files.createDirectories(Versions.directory(id)).resolve(".install.lock");
        try(var channel=java.nio.channels.FileChannel.open(lockPath,StandardOpenOption.CREATE,StandardOpenOption.WRITE);
            var lock=channel.tryLock()){
            if(lock==null)throw new IOException(display(id)+" 正在安装，请勿重复操作");
            if(Versions.installed(id))throw new IOException(display(id)+" 已安装，请切换到已有实例");
            var profile=installNew(release,kind,javaBin,status,id,null);
            if(!id.equals("26.1"))Versions.write(profile.dir().resolve("installed.json"),profile);
            return profile;
        }catch(java.nio.channels.OverlappingFileLockException e){
            throw new IOException(display(id)+" 正在安装，请勿重复操作",e);
        }
    }
    static Versions.Profile installNew(Versions.Release release,String kind,String javaBin,Consumer<String> status,String id,String pin)throws Exception{
        String ver=release.id();
        if(kind.equals("fabric")&&pin==null)return Versions.install(release,status);
        Management.ensureStopped(id);
        var v=ver.equals("26.1")?metadata("game"):Versions.vanilla(release);
        Versions.compatibility(v);
        if(kind.equals("fabric")){
            var p=Versions.fabric(id,pin,v);
            prepare(p,status);
            return p;
        }
        boolean neo=kind.equals("neoforge");
        String repo=neo?NEO:FORGE;
        status.accept("匹配 "+display(id));
        String loader=pin!=null?(kind.equals("forge")?ver+"-"+pin:pin):external(id)?latest(text(repo+"maven-metadata.xml"),ver,neo):"";
        var p=new Versions.Profile(id,loader,v,empty(v));
        var client=cache.resolve(p.client());
        var from=cache.resolve(ver.equals("26.1")?"client.jar":"clients/"+ver+".jar");
        if(!Modpacks.isPack(id)&&!Files.exists(client)&&valid(from,s(v.getAsJsonObject("downloads").getAsJsonObject("client"),"sha1"))){
            Files.createDirectories(client.getParent());Files.copy(from,client);
        }
        prepare(p,status);
        if(external(id)){
            status.accept("下载并验证 "+label(id)+" "+loader);
            String url=repo+loader+"/"+kind+"-"+loader+"-installer.jar";
            String hash=text(url+".sha1").split("\\s+")[0];
            if(!hash.matches("[a-fA-F0-9]{40}"))throw new IOException("安装器校验值无效");
            Path installer=new FileTask("installers/"+hash+".jar",url,hash).fetch();
            Path dir=Files.createDirectories(p.dir().resolve("loader")),baseDir=Files.createDirectories(dir.resolve("versions/"+ver));
            Path profiles=dir.resolve("launcher_profiles.json");
            if(!Files.exists(profiles))Files.writeString(profiles,"{\"profiles\":{}}");
            Files.copy(client,baseDir.resolve(ver+".jar"),StandardCopyOption.REPLACE_EXISTING);
            Versions.write(baseDir.resolve(ver+".json"),v);
            String target;
            try(var z=new ZipFile(installer.toFile());var in=z.getInputStream(z.getEntry("version.json"))){
                target=s(JsonParser.parseReader(new InputStreamReader(in,UTF_8)).getAsJsonObject(),"id");
            }
            if(!target.matches("[a-zA-Z0-9._+-]+")||target.contains(".."))throw new IOException("无效的安装目录");
            status.accept("运行 "+label(id)+" 官方安装器，首次安装可能需要几分钟…");
            Path log=dir.resolve("install.log");
            var proc=new ProcessBuilder(Versions.javaFor(p.major(),javaBin),"-Djava.awt.headless=true","-jar",installer.toString(),"--installClient",dir.toString()).directory(dir.toFile()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
            try{
                if(!proc.waitFor(20,TimeUnit.MINUTES)||proc.exitValue()!=0)throw new IOException("加载器安装失败，请查看 "+log);
            }finally{if(proc.isAlive())proc.destroyForcibly();}
            var f=JsonParser.parseString(Files.readString(dir.resolve("versions/"+target+"/"+target+".json"))).getAsJsonObject();
            if(!ver.equals(s(f,"inheritsFrom")))throw new IOException("安装器版本不匹配");
            p=new Versions.Profile(id,loader,v,f);
            prepare(p,status);
        }
        return p;
    }
    static String module(String name){return name.split(":")[0]+":"+name.split(":")[1];}
    static Path libs(Versions.Profile p){return p.dir().resolve("loader/libraries");}
    static void addLibraries(Versions.Profile p,Set<String> modules,StringJoiner cp)throws Exception{
        for(var e:p.fabric().getAsJsonArray("libraries")){
            var lib=e.getAsJsonObject();if(!Versions.mac(lib))continue;
            var a=lib.getAsJsonObject("downloads").getAsJsonObject("artifact");
            Path path=libs(p).resolve(s(a,"path")).normalize();
            if(!path.startsWith(libs(p))||!Files.isRegularFile(path))throw new IOException("加载器依赖缺失，请重新安装 "+path.getFileName());
            modules.add(module(s(lib,"name")));cp.add(path.toString());
        }
    }
    static String arg(String raw,Versions.Profile p,String cp){
        return raw.replace("${library_directory}",libs(p).toString()).replace("${classpath_separator}",File.pathSeparator)
                .replace("${version_name}",s(p.fabric(),"id")).replace("${classpath}",cp).replace("${natives_directory}",p.dir().resolve("game/natives").toString());
    }
    // Forge's module reader fails on non-ASCII jar URIs. Keep the game and saves in place.
    static Path portableClasspath(List<String> cmd)throws IOException{
        int i=cmd.indexOf("-cp")+1;
        if(i==0||!type(mc).equals("forge")||cmd.get(i).chars().allMatch(ch->ch<128))return null;
        var dir=Files.createTempDirectory("mclg-cp-");
        try{
            var join=new StringJoiner(File.pathSeparator);
            int n=0;
            for(String entry:cmd.get(i).split(File.pathSeparator)){
                var src=Path.of(entry);
                if(!Files.isRegularFile(src)){join.add(entry);continue;}
                Path target=Files.createDirectory(dir.resolve(""+n++)).resolve(src.getFileName());
                try{Files.createLink(target,src);}catch(IOException e){Files.copy(src,target);}
                join.add(target.toString());
            }
            cmd.set(i,join.toString());return dir;
        }catch(IOException e){cleanup(dir);throw e;}
    }
    static void cleanup(Path dir){
        if(dir==null)return;
        try(var walk=Files.walk(dir)){
            for(Path p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);
        }catch(IOException ignored){}
    }
}
