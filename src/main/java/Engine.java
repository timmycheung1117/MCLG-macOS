import com.google.gson.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.io.*;
import java.net.*;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;

import java.util.function.Consumer;
import java.security.*;
import java.util.zip.*;
import static java.nio.charset.StandardCharsets.UTF_8;

class Engine {
    static final Path support=Path.of(System.getProperty("user.home"),"Library/Application Support");
    static final Path home=Path.of(System.getProperty("mclg.dir",support.resolve("MCLG/26.1").toString()));
    // Keep isolated game/test directories independent from the user's launcher.
    static final Path jarUpdates=(System.getProperty("mclg.dir")==null?support.resolve("MCLG"):home).resolve("jar-updates");
    static final Path base=System.getProperty("mclg.dir")==null?home.getParent():home.resolve("instances"),cache=home.resolve("cache");
    static volatile Path root=home,game=root.resolve("game");
    static volatile String mc="26.1";
    static volatile Versions.Profile active;
    static final HttpClient http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();
    static final String LAUNCHER_VERSION=Updates.VERSION;
    static String currentJava(){return Path.of(System.getProperty("java.home"),"bin","java").toString();}
    static ProcessBuilder updatedLauncher(Path jar,String[] args){
        var command=new ArrayList<>(List.of(currentJava(),"-Dmclg.loadedUpdate=true","-Duser.home="+System.getProperty("user.home")));
        if(System.getProperty("os.name").startsWith("Mac"))command.add("-Xdock:name=MCLG");
        if(System.getProperty("mclg.dir")!=null)command.add("-Dmclg.dir="+home);
        command.add("-jar");
        command.add(jar.toString());
        command.addAll(Arrays.asList(args));
        return new ProcessBuilder(command).inheritIO();
    }
    static final String USER_AGENT="MCLG/"+LAUNCHER_VERSION+" (macOS Minecraft launcher)";
    // The launcher must also time out if a host stops sending data after HTTP headers.
    static HttpURLConnection updateConnection(URI uri,int connectMillis,int readMillis)throws IOException{
        var connection=(HttpURLConnection)uri.toURL().openConnection();
        connection.setConnectTimeout(connectMillis);
        connection.setReadTimeout(readMillis);
        connection.setInstanceFollowRedirects(false);
        connection.setUseCaches(false);
        connection.setRequestProperty("User-Agent",USER_AGENT);
        connection.setRequestProperty("Connection","close");
        return connection;
    }
    static HttpResponse<InputStream> get(String url) throws Exception {
        var req=HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofMinutes(3))
            .header("User-Agent",USER_AGENT).build();
        var r=http.send(req,HttpResponse.BodyHandlers.ofInputStream());
        if(r.statusCode()!=200){r.body().close();throw new IOException("HTTP "+r.statusCode()+" • "+url);}
        return r;
    }
    static byte[] resource(String name)throws IOException{
        try(var stream=Engine.class.getResourceAsStream("/"+name)){return Objects.requireNonNull(stream,name).readAllBytes();}
    }
    static JsonObject metadata(String name)throws IOException{
        return JsonParser.parseString(new String(resource(name+".json"),UTF_8)).getAsJsonObject();
    }
    static String s(JsonObject o,String key){return o.get(key).getAsString();}
    private record AssetState(long size,java.nio.file.attribute.FileTime modified,Object key){
        String stamp(){return size+"-"+modified+"-"+key;}
    }
    private static AssetState state(Path p){
        try{
            var a=Files.readAttributes(p,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
            return a.isRegularFile()?new AssetState(a.size(),a.lastModifiedTime(),a.fileKey()):null;
        }catch(IOException missing){return null;}
    }
    // Never trust a persistent stamp for executable files. Within this launcher process
    // a changed inode, modification time or macOS change time invalidates the digest.
    private record Verified(String hash, Object file, long size, Object modified, Object changed){}
    private static final Map<Path,Verified> checked=Collections.synchronizedMap(
        new LinkedHashMap<>(256,.75f,true){
            protected boolean removeEldestEntry(Map.Entry<Path,Verified> e){return size()>2048;}
        });
    private static Verified fingerprint(Path p,String hash){
        try{
            var a=Files.readAttributes(p,"unix:isRegularFile,fileKey,size,lastModifiedTime,ctime",LinkOption.NOFOLLOW_LINKS);
            if(!Boolean.TRUE.equals(a.get("isRegularFile"))||a.get("fileKey")==null||a.get("ctime")==null)return null;
            return new Verified(hash,a.get("fileKey"),(Long)a.get("size"),a.get("lastModifiedTime"),a.get("ctime"));
        }catch(IOException|UnsupportedOperationException|IllegalArgumentException e){return null;}
    }
    private static final ThreadLocal<byte[]> bufferPool=ThreadLocal.withInitial(()->new byte[65536]);
    // Share the in-process digest cache between update scans. Installation still
    // verifies the actual bytes again before replacing a file.
    static String scanHash(Path path)throws Exception{
        var saved=checked.get(path);
        if(saved!=null&&saved.hash().length()==128&&saved.equals(fingerprint(path,saved.hash())))return saved.hash();
        var before=fingerprint(path,"");
        String hash;
        try(var in=Files.newInputStream(path,LinkOption.NOFOLLOW_LINKS)){
            hash=digest(in,null,"SHA-512");
        }
        if(before!=null){
            if(!before.equals(fingerprint(path,"")))throw new IOException("检测期间文件已改变");
            checked.put(path,new Verified(hash,before.file(),before.size(),before.modified(),before.changed()));
        }
        return hash;
    }
    static boolean transfer(InputStream in,OutputStream out,String hash)throws Exception{
        return digest(in,out,hash.length()==40?"SHA-1":"SHA-512").equalsIgnoreCase(hash);
    }
    private static String digest(InputStream in,OutputStream out,String algorithm)throws Exception{
        var digest=MessageDigest.getInstance(algorithm);
        byte[] buffer=bufferPool.get();
        for(int n;(n=in.read(buffer))!=-1;){
            if(Thread.currentThread().isInterrupted())throw new InterruptedException();
            digest.update(buffer,0,n);
            if(out!=null)out.write(buffer,0,n);
        }
        return HexFormat.of().formatHex(digest.digest());
    }
    static boolean valid(Path file,String hash)throws Exception{
        if(!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS))return false;
        try(var in=Files.newInputStream(file)){return transfer(in,null,hash);}
    }
    static boolean copyVerified(InputStream in,Path tmp,String hash)throws Exception{
        try(var out=new BufferedOutputStream(Files.newOutputStream(tmp),65536)){
            return transfer(in,out,hash);
        }
    }
    static long sizeOf(JsonObject data,String key){
        return data.has(key)&&!data.get(key).isJsonNull()?data.get(key).getAsLong():-1;
    }
    static volatile boolean desktop;
    static final class RepairNeeded extends IOException{}
    record FileTask(String path,String url,String hash,long size){
        FileTask(String path,String url,String hash){this(path,url,hash,-1);}
        Path target(){return cache.resolve(path);}
        boolean remember(){
            return path.startsWith("libraries/")||path.startsWith("clients/")||path.startsWith("downloads/")||
                path.equals("client.jar")||path.startsWith("assets/indexes/");
        }
        boolean unchanged(){
            var out=target();
            var known=checked.get(out);
            return known!=null&&known.equals(fingerprint(out,hash));
        }
        // Read-only preflight. A changed file fingerprint still forces a new digest at launch.
        boolean cached()throws Exception{
            var out=target();
            boolean remember=remember();
            Verified before=remember?fingerprint(out,hash):null;
            if(before!=null&&before.equals(checked.get(out)))return true;
            if(!valid(out,hash))return false;
            if(before!=null&&before.equals(fingerprint(out,hash)))checked.put(out,before);
            return true;
        }
        Path fetch()throws Exception{return fetch(false);}
        Path fetch(boolean packSource)throws Exception{return fetch(packSource,List.of());}
        Path fetch(boolean packSource,List<String> alternatives)throws Exception{
            var out=target();
            boolean remember=remember();
            if(cached()){DownloadProgress.finish(hash);return out;}
            Files.createDirectories(out.getParent());
            var tmp=Files.createTempFile(out.getParent(),"part",null);
            try{
                Path local=support.resolve("minecraft").resolve(path);
                if(path.startsWith("clients/")||path.equals("client.jar")){
                    String version=path.equals("client.jar")?"26.1":Loaders.version(out.getFileName().toString().replaceFirst("[.]jar$",""));
                    var candidates=new ArrayList<Path>();
                    candidates.add(cache.resolve("clients/packs/"+version+".jar"));
                    for(String kind:Loaders.TYPES){
                        String id=Loaders.key(version,kind);
                        candidates.add(cache.resolve(id.equals("26.1")?"client.jar":"clients/"+id+".jar"));
                    }
                    candidates.add(support.resolve("minecraft/versions/"+version+"/"+version+".jar"));
                    for(var file:candidates)if(!out.equals(file)&&Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)){
                        local=file;break;
                    }
                }
                boolean copied=false;
                if(Files.isRegularFile(local,LinkOption.NOFOLLOW_LINKS)){
                    try(var in=Files.newInputStream(local)){copied=copyVerified(in,tmp,hash);}
                    catch(IOException ignored){/* Try the original URL if the local copy is inaccessible. */}
                }
                if(!copied){
                    if(desktop)throw new RepairNeeded();
                    Transfers.awaitResume();
                    Transfers.download(this,tmp,packSource,alternatives);
                }
                var original=remember?fingerprint(tmp,hash):null;
                Files.move(tmp,out,StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);
                if(remember){
                    var after=fingerprint(out,hash);
                    if(after!=null&&original!=null&&original.file().equals(after.file())&&original.modified().equals(after.modified()))checked.put(out,after);
                }
                return out;
            }finally{DownloadProgress.finish(hash);Files.deleteIfExists(tmp);}
        }
    }
    private record Asset(FileTask task,Path path){}
    private record Index(String digest,List<Asset> assets){}
    private static volatile Index recentIndex;
    private static List<Asset> readAssets(FileTask task)throws Exception{
        return parseAssets(task,task.fetch());
    }
    private static List<Asset> parseAssets(FileTask task,Path path)throws Exception{
        var old=recentIndex;
        if(old!=null&&old.digest().equals(task.hash()))return old.assets();
        var assets=new LinkedHashMap<String,FileTask>();
        try(var input=Files.newBufferedReader(path)){
            var objects=JsonParser.parseReader(input).getAsJsonObject().getAsJsonObject("objects");
            for(var entry:objects.entrySet()){
                String h=s(entry.getValue().getAsJsonObject(),"hash");
                if(!h.matches("[0-9a-f]{40}"))throw new IOException("无效的游戏资源索引");
                if(assets.containsKey(h))continue;
                String part=h.substring(0,2)+"/"+h;
                assets.put(h,new FileTask("assets/objects/"+part,"https://resources.download.minecraft.net/"+part,h,sizeOf(entry.getValue().getAsJsonObject(),"size")));
            }
        }
        var value=new Index(task.hash(),assets.values().stream().map(a->new Asset(a,a.target())).toList());
        recentIndex=value;
        return value.assets();
    }
    private record StampTable(Path file,Verified key,Properties data,Map<String,AssetState> matched){
        boolean matches(Asset asset){
            FileTask task=asset.task();
            // Still stat every object, but format the file time only on a cache miss.
            AssetState current=state(asset.path());
            if(current==null)return false;
            if(current.equals(matched.get(task.hash())))return true;
            if(!current.stamp().equals(data.getProperty(task.hash())))return false;
            matched.put(task.hash(),current);
            return true;
        }
    }
    private static volatile StampTable lastTable;
    private static StampTable assetStamps(Path path){
        var old=lastTable;
        var key=fingerprint(path,"");
        if(key!=null&&old!=null&&old.file().equals(path)&&key.equals(old.key()))return old;
        var data=new Properties();
        if(Files.isRegularFile(path))try(var in=new BufferedInputStream(Files.newInputStream(path))){
            data.load(in);
        }catch(IOException|IllegalArgumentException invalid){data.clear();}
        return lastTable=new StampTable(path,key,data,new ConcurrentHashMap<>());
    }
    private static final ExecutorService scansPool=Executors.newFixedThreadPool(10,r->{
        var t=new Thread(r,"MCLG cache scan");t.setDaemon(true);return t;
    });
    private static List<Future<List<FileTask>>> scanAssets(List<Asset> all,StampTable verified){
        var groups=new ArrayList<Future<List<FileTask>>>();
        for(int start=0;start<all.size();start+=192){
            var group=all.subList(start,Math.min(start+192,all.size()));
            groups.add(scansPool.submit(()->{
                var missing=new ArrayList<FileTask>();
                for(var asset:group){
                    if(Thread.currentThread().isInterrupted())throw new InterruptedException();
                    if(!verified.matches(asset))missing.add(asset.task());
                }
                return missing;
            }));
        }
        return groups;
    }
    private static List<FileTask> collectScans(List<Future<List<FileTask>>> groups)throws Exception{
        var pending=new ArrayList<FileTask>();
        try{
            for(var scan:groups)pending.addAll(scan.get());
            return pending;
        }finally{
            for(var scan:groups)if(!scan.isDone())scan.cancel(true);
        }
    }
    private static void prepareFiles(FileTask index,Path stamps,Map<String,FileTask> jobs,Consumer<String> status)throws Exception{
        var pool=Executors.newFixedThreadPool(32);
        try{
            // Let network transfers and library checks run while reading the asset index.
            var results=new ExecutorCompletionService<Path>(pool);
            var old=recentIndex;
            // Start cached object scans immediately, in parallel with library stat calls.
            boolean ready=old!=null&&old.digest().equals(index.hash())&&index.unchanged();
            Future<List<Asset>> objects=ready?null:pool.submit(()->readAssets(index));
            var verified=assetStamps(stamps);
            var groups=ready?scanAssets(old.assets(),verified):null;
            int outstanding=0;
            var client=jobs.get("client");
            if(!client.unchanged()){DownloadProgress.plan(client.hash(),client.size());results.submit(client::fetch);outstanding++;}
            var libraries=new ArrayList<>(jobs.values());
            libraries.remove(client);
            libraries.removeIf(FileTask::unchanged);
            outstanding+=libraries.size();
            libraries.sort(Comparator.comparingLong(FileTask::size).reversed());
            libraries.forEach(f->DownloadProgress.plan(f.hash(),f.size()));
            for(var item:libraries)results.submit(item::fetch);
            var pending=collectScans(ready?groups:scanAssets(objects.get(),verified));
            pending.sort(Comparator.comparingLong(FileTask::size).reversed());
            pending.forEach(f->DownloadProgress.plan(f.hash(),f.size()));
            for(var asset:pending)results.submit(asset::fetch);
            int total=outstanding+pending.size();
            for(int i=1;i<=total;i++){
                results.take().get();
                if(i%25==0||i==total)status.accept("校验与安装   "+i+" / "+total);
            }
            if(!pending.isEmpty())try{
                var updated=(Properties)verified.data().clone();
                for(var a:pending){
                    var key=state(a.target());
                    if(key!=null)updated.setProperty(a.hash(),key.stamp());
                }
                Path temp=Files.createTempFile(cache,"verified-",".tmp");
                try{
                    try(var stream=new BufferedOutputStream(Files.newOutputStream(temp))){updated.store(stream,"MCLG asset cache");}
                    Files.move(temp,stamps,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
                }finally{Files.deleteIfExists(temp);}
            }catch(IOException ignored){/* Cache is optional; recheck on next launch. */}
        }finally{pool.shutdownNow();}
    }
    static FileTask task(String path,JsonObject d){return new FileTask(path,s(d,"url"),s(d,"sha1"),sizeOf(d,"size"));}
    static List<String> prepare(Consumer<String> status)throws Exception{
        return prepare(active==null?Versions.read(mc):active,status);
    }
    private static final ExecutorService preflight=Executors.newSingleThreadExecutor(r->{
        var t=new Thread(r,"MCLG preflight");t.setDaemon(true);t.setPriority(Thread.MIN_PRIORITY);return t;
    });
    private static Future<?> warming;
    static synchronized void warm(Versions.Profile profile){
        if(warming!=null)warming.cancel(true);
        warming=preflight.submit(()->{
            try{prepare(profile,s->{},true);}
            catch(Exception ignored){/* The actual launch checks again and repairs missing files. */}
        });
    }
    static List<String> prepare(Versions.Profile profile,Consumer<String> status)throws Exception{
        return prepare(profile,status,false);
    }
    private static List<String> prepare(Versions.Profile profile,Consumer<String> status,boolean warm)throws Exception{
        Path game=profile.dir().resolve("game");
        if(!warm)for(String dir:List.of("mods","shaderpacks","resourcepacks","looks","natives"))Files.createDirectories(game.resolve(dir));
        var v=profile.vanilla();var f=profile.fabric();
        var index=v.getAsJsonObject("assetIndex");
        status.accept("读取资源索引…");
        var idx=task("assets/indexes/"+profile.index()+".json",index);
        var jobs=new LinkedHashMap<String,FileTask>();
        var fabricModules=new HashSet<String>();
        var cp=new StringJoiner(":");
        boolean external=Loaders.external(profile.id())&&f.has("id");
        if(external)Loaders.addLibraries(profile,fabricModules,cp);
        else for(var x:f.getAsJsonArray("libraries")){
            var lib=x.getAsJsonObject();
            fabricModules.add(s(lib,"name").replaceFirst(":[^:]+$",""));
            String path=Versions.mavenPath(lib);
            String hash=lib.has("sha1")?s(lib,"sha1"):"7c7f9831e9f27b303d5d08decb5f4258a9f03296";
            jobs.put(path,new FileTask("libraries/"+path,s(lib,"url")+path,hash,sizeOf(lib,"size")));
        }
        for(var x:v.getAsJsonArray("libraries")){
            var lib=x.getAsJsonObject();
            if(external&&fabricModules.contains(Loaders.module(s(lib,"name")))||fabricModules.contains(s(lib,"name").replaceFirst(":[^:]+$","")))continue;
            if(!Versions.mac(lib)||!lib.getAsJsonObject("downloads").has("artifact"))continue;
            var d=lib.getAsJsonObject("downloads").getAsJsonObject("artifact");
            jobs.put(s(d,"path"),task("libraries/"+s(d,"path"),d));
        }
        jobs.put("client",task(profile.client(),v.getAsJsonObject("downloads").getAsJsonObject("client")));
        var stamps=cache.resolve("verified-"+profile.index()+".properties");
        if(warm){
            // Local disk only. Cancellation propagates to scans when switching instances.
            var checks=new ArrayList<Callable<Boolean>>();
            checks.add(()->{
                if(!idx.cached())return false;
                parseAssets(idx,idx.target());
                assetStamps(stamps);
                return true;
            });
            jobs.values().stream().sorted(Comparator.comparingLong(FileTask::size).reversed())
                .forEach(job->checks.add(job::cached));
            if(scansPool.invokeAll(checks).get(0).get())
                collectScans(scanAssets(parseAssets(idx,idx.target()),assetStamps(stamps)));
            return List.of();
        }
        jobs.values().forEach(j->cp.add(j.target().toString()));
        prepareFiles(idx,stamps,jobs,status);
        var args=new ArrayList<String>();
        for(var x:f.getAsJsonObject("arguments").getAsJsonArray("jvm"))args.add(external?Loaders.arg(x.getAsString(),profile,cp.toString()):x.getAsString().replace("= ","=").strip());
        if(profile.major()>=25)args.addAll(List.of("--sun-misc-unsafe-memory-access=allow","--enable-native-access=ALL-UNNAMED"));
        args.addAll(List.of("-XstartOnFirstThread",
            "-Dminecraft.launcher.brand=MCLG","-Dminecraft.launcher.version="+LAUNCHER_VERSION,"-cp",cp.toString(),s(f,"mainClass")));
        if(external)for(var x:f.getAsJsonObject("arguments").getAsJsonArray("game"))args.add(Loaders.arg(x.getAsString(),profile,cp.toString()));
        return args;
    }
    // Keep loader caches valid when a bundled component has not changed.
    static void ensureComponent(Path file,byte[] bytes)throws IOException{
        if(Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)&&Files.size(file)==bytes.length){
            try(var input=Files.newInputStream(file,LinkOption.NOFOLLOW_LINKS)){
                if(Arrays.equals(input.readNBytes(bytes.length+1),bytes))return;
            }
        }
        var temp=Files.createTempFile(file.getParent(),"component-",".tmp");
        try{
            Files.write(temp,bytes);
            Files.move(temp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        }finally{Files.deleteIfExists(temp);}
    }
    private static ZipEntry componentEntry(String name){
        var entry=new ZipEntry(name);
        entry.setTime(0);
        return entry;
    }
    static Process start(List<String> args,String name,Auth.Account account,String java,int memory)throws Exception{
        var profile=active==null?Versions.read(mc):active;
        java=Versions.javaFor(profile.major(),java);
        if(account!=null)name=account.name;
        if(account==null&&!name.matches("[a-zA-Z0-9_]{3,16}"))throw new IOException("昵称需为 3–16 位英文字母、数字或下划线");
        var uuid=account!=null?account.id:UUID.nameUUIDFromBytes(("OfflinePlayer:"+name).getBytes(UTF_8));
        var cmd=new ArrayList<>(List.of(java,"-Xmx"+memory+"G","-Xdock:name="+(Modpacks.isPack(mc)?Modpacks.caption(mc):"Minecraft "+Loaders.display(mc)),"-Dmclg.player="+uuid));
        // Delay expensive top-tier compilation of one-off startup code. Keep C2 for hot game code.
        if(profile.major()==25&&Runtime.version().feature()==25&&System.getProperty("java.vm.name","").contains("Server VM")
            &&Files.isSameFile(Path.of(java),Path.of(currentJava()))){
            cmd.addAll(List.of("-Xms512M","-XX:Tier4InvocationThreshold=15000","-XX:Tier4CompileThreshold=45000","-XX:Tier4BackEdgeThreshold=120000"));
        }
        Path dock=root.resolve("MCLG.png");
        if(!Files.isRegularFile(dock))javax.imageio.ImageIO.write(Landscape.logo(),"png",dock.toFile());
        cmd.add("-Xdock:icon="+dock);
        if(Loaders.type(mc).equals("fabric")){
        if(Loaders.version(mc).matches("1\\.1[4-8](\\.[0-9]+)?")){
            Path fix=root.resolve("mac-window.jar");
            var bytes=new ByteArrayOutputStream();
            try(var zip=new ZipOutputStream(bytes)){
                for(String entry:List.of("fabric.mod.json","mclg.mac.json","mclg/mac/MacWindow.class")){
                    zip.putNextEntry(componentEntry(entry));zip.write(resource("mac/"+entry));
                }
            }
            ensureComponent(fix,bytes.toByteArray());
            cmd.add("-Dfabric.addMods="+fix);
        }
        Path looks=game.resolve("looks");
        Path mod=game.resolve("mods/mclg-local-look.jar");
        if(Files.exists(game.resolve("mods/mclg-local-look.jar.disabled")))mod=game.resolve("mods/mclg-local-look.jar.disabled");
        if(!Files.exists(looks.resolve("removed"))&&(Files.exists(looks.resolve("skin.png"))||Files.exists(looks.resolve("cape.png")))){
            var bytes=new ByteArrayOutputStream();
            try(var zip=new ZipOutputStream(bytes)){
                boolean named=!mc.startsWith("1.");
                String mixin=named?"LocalLook":Loaders.version(mc).matches("1\\.(1[4-9](\\.[0-9]+)?|20(\\.1)?)")?"LegacyLook":"RecordLook";
                cmd.add("-Dmclg.named="+named);
                for(String entry:List.of("fabric.mod.json","mclg/appearance/Textures.class","mclg/mixins/"+mixin+".class")){
                    zip.putNextEntry(componentEntry(entry));
                    zip.write(resource("appearance/"+entry));
                }
                zip.putNextEntry(componentEntry("mclg.mixins.json"));
                zip.write(new Gson().toJson(new TreeMap<>(Map.of("required",true,"package","mclg.mixins",
                    "compatibilityLevel","JAVA_17","client",List.of(mixin),"injectors",Map.of("defaultRequire",1)))).getBytes(UTF_8));
                for(String type:List.of("skin","cape")){
                    var file=looks.resolve(type+".png");
                    if(Files.exists(file)){
                        cmd.add("-Dmclg."+type+"=true");
                    }
                }
            }
            ensureComponent(mod,bytes.toByteArray());
            cmd.add("-Dmclg.slim="+Files.exists(looks.resolve("slim")));
        }else if(!Files.exists(looks.resolve("removed")))Files.deleteIfExists(mod);
        }
        else{
            Path dir=game.resolve("looks");
            boolean skin=Files.isRegularFile(dir.resolve("skin.png")),cape=Files.isRegularFile(dir.resolve("cape.png"));
            if((skin||cape)&&!Files.exists(dir.resolve("removed"))){
                Path jar=root.resolve("mclg-look.jar");
                ensureComponent(jar,resource("look.jar"));
                cmd.add("-Dmclg.named=true");cmd.add("-Dmclg.skin="+skin);cmd.add("-Dmclg.cape="+cape);
                cmd.add("-Dmclg.slim="+Files.exists(dir.resolve("slim")));
                cmd.add("-javaagent:"+jar+"="+Loaders.version(mc)+":"+Loaders.type(mc));
            }
        }
        if(account!=null){
            args=new ArrayList<>(args);
            int cp=args.indexOf("-cp")+1;
            args.set(cp,args.get(cp)+File.pathSeparator+Path.of(Engine.class.getProtectionDomain().getCodeSource().getLocation().toURI()));
            args.add(cp+1,"SessionBridge");
        }
        cmd.addAll(args);
        cmd.addAll(List.of("--username",name,"--version",Loaders.external(mc)?s(profile.fabric(),"id"):Loaders.version(mc),"--gameDir",game.toString(),"--assetsDir",cache.resolve("assets").toString(),
            "--assetIndex",profile.index(),"--uuid",uuid.toString(),"--versionType","release"));
        if(account==null)cmd.addAll(List.of("--accessToken","0","--disableMultiplayer","--disableChat"));
        else{
            cmd.addAll(List.of("--clientId",account.client));
            if(!account.xuid.isBlank())cmd.addAll(List.of("--xuid",account.xuid));
        }

        Path portable=Loaders.portableClasspath(cmd);
        Process proc;
        try{proc=new ProcessBuilder(cmd).directory(game.toFile()).redirectErrorStream(true).redirectOutput(root.resolve("launch.log").toFile()).start();}catch(IOException ex){Loaders.cleanup(portable);throw ex;}
        if(portable!=null)proc.onExit().thenRun(()->Loaders.cleanup(portable));
        if(account!=null)try(var pipe=new DataOutputStream(proc.getOutputStream())){pipe.writeUTF(account.token);}
        try{Files.writeString(root.resolve("running.pid"),Long.toString(proc.pid()));}catch(IOException ignored){}
        return proc;
    }
    public static void main(String[] args)throws Exception{
        var opts=prepare(System.out::println);
        if(args.length>0)System.out.println(start(opts,"MCLG_Test",null,currentJava(),3).waitFor());
    }
}
