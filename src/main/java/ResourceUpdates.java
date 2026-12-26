import com.google.gson.*;
import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.security.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Update only the selected instance and resource category, using exact content identities. */
final class ResourceUpdates extends Catalog {
    interface Index extends Source {
        JsonObject lookup(List<String> hashes,int kind,boolean latest)throws Exception;
    }
    static final Index MODRINTH=new Index(){
        public JsonElement load(String endpoint)throws Exception{return api(endpoint);}
        public JsonObject lookup(List<String> hashes,int kind,boolean latest)throws Exception{
            var body=new JsonObject();
            body.addProperty("algorithm","sha512");
            body.add("hashes",new Gson().toJsonTree(hashes));
            if(latest){
                body.add("game_versions",new Gson().toJsonTree(List.of(Loaders.version(mc))));
                body.add("loaders",new Gson().toJsonTree(List.of(loader(kind))));
                body.add("version_types",new Gson().toJsonTree(List.of("release")));
            }
            var request=HttpRequest.newBuilder(URI.create("https://api.modrinth.com/v2/version_files"+(latest?"/update":"")))
                .header("User-Agent",USER_AGENT).header("Content-Type","application/json")
                .timeout(Duration.ofSeconds(45)).POST(HttpRequest.BodyPublishers.ofString(body.toString())).build();
            var res=http.send(request,HttpResponse.BodyHandlers.ofString(UTF_8));
            if(res.statusCode()==429)throw new IOException("Modrinth 请求频繁，请稍后重试。");
            if(res.statusCode()!=200)throw new IOException("Modrinth 检测更新失败，HTTP "+res.statusCode()+"。请稍后重试。");
            return JsonParser.parseString(res.body()).getAsJsonObject();
        }
    };
    record Local(Path path,boolean enabled,String hash){
        String name(){return path.getFileName().toString();}
    }
    record Change(String project,Local old,Download file,boolean enable){
        boolean reuse(){return old!=null&&file.hash().equals(old.hash());}
        Path target(){
            if(reuse())return old.path();
            if(enable)return file.target();
            if(file.kind()==0)return file.target().resolveSibling(file.name()+".disabled");
            return Management.location(game,file.kind(),false).resolve(file.name());
        }
    }
    record Offer(String current,String next,List<Change> files){
        Change main(){return files.get(0);}
    }
    record Scan(String instance,Path directory,int kind,int checked,List<Offer> offers,List<String> skipped){
        void verify()throws IOException{
            if(!mc.equals(instance)||!game.equals(directory))throw new IOException("游戏实例已切换，请重新检测。");
            Management.ensureStopped(instance);
        }
    }
    private static String sha(Path p)throws Exception{
        if(!Files.isRegularFile(p,NOFOLLOW_LINKS))throw new IOException("文件已移走或被替换");
        var digest=MessageDigest.getInstance("SHA-512");
        try(var in=new DigestInputStream(Files.newInputStream(p,NOFOLLOW_LINKS),digest)){
            in.transferTo(OutputStream.nullOutputStream());
        }
        return HexFormat.of().formatHex(digest.digest());
    }
    private static List<Local> inventory(int kind,List<String> skipped,Consumer<String> status)throws Exception{
        var found=new ArrayList<Local>();
        for(boolean enabled:new boolean[]{true,false}){
            if(!enabled&&kind==0)break;
            Path dir=kind==0?game.resolve(dirs[0]):Management.location(game,kind,enabled);
            Management.checkFolder(root,dir);
            if(!Files.isDirectory(dir,NOFOLLOW_LINKS))continue;
            try(var paths=Files.list(dir)){
                for(var p:paths.sorted().toList()){
                    String n=p.getFileName().toString().toLowerCase(Locale.ROOT);
                    if(n.startsWith(".")||Files.isSymbolicLink(p))continue;
                    if(kind==0){
                        if(!n.matches(".+\\.jar(\\.disabled)?")||n.matches("mclg-local-look\\.jar(\\.disabled)?"))continue;
                    }else if(Files.isDirectory(p,NOFOLLOW_LINKS)){
                        if(Management.packFile(p,kind))skipped.add(p.getFileName()+" · 文件夹需手动更新");
                        continue;
                    }else if(!n.endsWith(".zip"))continue;
                    if(!Files.isRegularFile(p,NOFOLLOW_LINKS))continue;
                    if(found.size()%10==0)status.accept("正在识别"+labels[kind]+"文件   ·   "+(found.size()+1));
                    try{found.add(new Local(p,enabled&&!n.endsWith(".disabled"),sha(p)));}
                    catch(IOException unreadable){skipped.add(p.getFileName()+" · 文件不可读");}
                }
            }
        }
        return found;
    }
    private static boolean containsFile(JsonObject v,String hash){
        if(v==null||!v.has("files"))return false;
        for(var f:v.getAsJsonArray("files")){
            var hashes=f.getAsJsonObject().getAsJsonObject("hashes");
            if(hashes!=null&&hash.equalsIgnoreCase(optional(hashes,"sha512")))return true;
        }
        return false;
    }
    private static Instant date(JsonObject v){return Instant.parse(s(v,"date_published"));}
    private static boolean newer(JsonObject old,JsonObject v,int k){
        return v!=null&&s(old,"project_id").equals(s(v,"project_id"))&&!s(old,"id").equals(s(v,"id"))
            &&"release".equals(optional(v,"version_type"))&&fits(v,k)&&date(v).isAfter(date(old));
    }
    private static JsonObject row(JsonObject rows,String key){
        var x=rows.get(key);return x!=null&&x.isJsonObject()?x.getAsJsonObject():null;
    }
    static Scan check(int kind,Index index,Consumer<String> status)throws Exception{
        String instance=mc;Path where=game;
        Management.ensureStopped(instance);
        var skipped=new ArrayList<String>();var offers=new ArrayList<Offer>();
        var local=inventory(kind,skipped,status);
        var hashes=local.stream().map(Local::hash).distinct().toList();
        var current=new JsonObject();var updates=new JsonObject();
        var pool=Executors.newFixedThreadPool(2);
        try{
            for(int offset=0;offset<hashes.size();offset+=50){
                var slice=hashes.subList(offset,Math.min(offset+50,hashes.size()));
                status.accept("正在向 Modrinth 检测"+labels[kind]+"更新   "+(offset+slice.size())+" / "+hashes.size());
                var before=pool.submit(()->index.lookup(slice,kind,false));
                var after=pool.submit(()->index.lookup(slice,kind,true));
                before.get().entrySet().forEach(e->current.add(e.getKey(),e.getValue()));
                after.get().entrySet().forEach(e->updates.add(e.getKey(),e.getValue()));
            }
        }finally{pool.shutdownNow();}
        var known=new LinkedHashMap<String,Local>();var duplicates=new HashSet<String>();
        for(var entry:local){
            var old=row(current,entry.hash());
            if(!containsFile(old,entry.hash())||optional(old,"project_id")==null){
                skipped.add(entry.name()+" · Modrinth 未识别");continue;
            }
            var key=s(old,"project_id");
            if(known.putIfAbsent(key,entry)!=null)duplicates.add(key);
        }
        for(var slot:known.entrySet()){
            String key=slot.getKey();Local entry=slot.getValue();
            var old=row(current,entry.hash());var next=row(updates,entry.hash());
            if(duplicates.contains(key)){skipped.add(entry.name()+" · 同一项目有多个文件，请先整理");continue;}
            if(next==null){skipped.add(entry.name()+" · 没有适配此实例的正式版");continue;}
            try{
                if(!s(next,"project_id").equals(key)||!fits(next,kind))throw new IOException("项目或加载器不匹配");
                if(!newer(old,next,kind)||containsFile(next,entry.hash()))continue;
                status.accept("检查新版前置   ·   "+entry.name());
                var planned=new LinkedHashMap<String,Download>();
                String fallback=resolveSelection(next,kind,planned,index);
                Download main=planned.get(key);
                if(main==null)throw new IOException("更新项目不匹配");
                if(!fallback.isEmpty()){
                    next=history(key,kind,index,false).stream().filter(r->r.id().equals(main.version()))
                        .findFirst().orElseThrow().data();
                    if(!newer(old,next,kind)||main.hash().equals(entry.hash())){
                        skipped.add(entry.name()+" · 新版本的前置不兼容，保留当前版本");continue;
                    }
                }
                var files=new ArrayList<Change>();
                for(var e:planned.entrySet()){
                    var d=e.getValue();
                    if(duplicates.contains(e.getKey()))throw new IOException("前置有多个副本，请先整理");
                    var installed=known.get(e.getKey());
                    if(installed!=null&&d.kind()!=kind)throw new IOException("前置类别不匹配");
                    if(installed!=null&&!e.getKey().equals(key)&&!installed.hash().equals(d.hash())){
                        var dep=row(updates,installed.hash());
                        if(dep==null||!d.version().equals(s(dep,"id")))dep=index.load("version/"+d.version()).getAsJsonObject();
                        if(!newer(row(current,installed.hash()),dep,d.kind())||!containsFile(dep,d.hash()))
                            throw new IOException("前置需要另一版本，不自动降级 · "+installed.name());
                    }
                    files.add(new Change(e.getKey(),installed,d,installed!=null?installed.enabled():entry.enabled()));
                }
                offers.add(new Offer(s(old,"version_number"),s(next,"version_number"),List.copyOf(files)));
            }catch(InterruptedException e){throw e;}
            catch(Exception ex){
                while(ex instanceof ExecutionException&&ex.getCause() instanceof Exception inner)ex=inner;
                skipped.add(entry.name()+" · "+Objects.toString(ex.getMessage(),"未能检查此版本"));
            }
        }
        return new Scan(instance,where,kind,local.size(),List.copyOf(offers),List.copyOf(skipped));
    }

    // Existing files keep their enabled state. A shared new dependency is enabled if
    // any of its requesting resources is enabled, and is downloaded only once.
    private static List<Change> merge(Scan scan,List<Offer> selected)throws IOException{
        var plan=new LinkedHashMap<String,Change>();
        for(var offer:selected){
            if(!scan.offers().contains(offer))throw new IOException("更新列表已变化，请重新检测。");
            for(var change:offer.files()){
                var other=plan.putIfAbsent(change.project(),change);
                if(other==null)continue;
                if(!change.file().equals(other.file())||!Objects.equals(change.old(),other.old()))
                    throw new IOException("所选项目要求不同版本的同一前置，请分开更新 · "+change.file().name());
                if(change.enable())plan.put(change.project(),change);
            }
        }
        return List.copyOf(plan.values());
    }
    private static void verifyOld(Local original)throws Exception{
        Management.checkFolder(root,original.path().getParent());
        if(!valid(original.path(),original.hash()))
            throw new IOException("文件已改变，请重新检测 · "+original.name());
    }
    private static Path fetch(Change c)throws Exception{
        var d=c.file();
        d.validate();
        if(c.old()!=null)verifyOld(c.old());
        if(c.reuse())return c.old().path();
        if(c.old()==null)return d.fetch();
        // A disabled ZIP can legitimately keep its filename across releases.
        // Fetch to cache without touching the installation, even in that case.
        var file=new FileTask("downloads/"+d.hash(),d.url(),d.hash(),d.size()).fetch();
        Catalog.check(file,d.kind());
        return file;
    }
    private static Map<Change,Path> prepare(List<Change> changes,Consumer<String> status)throws Exception{
        var files=new HashMap<Change,Path>();
        var pool=Executors.newFixedThreadPool(Math.min(16,changes.size()));
        try{
            var queue=new ExecutorCompletionService<Map.Entry<Change,Path>>(pool);
            for(var change:changes)queue.submit(()->Map.entry(change,fetch(change)));
            for(int i=1;i<=changes.size();i++){
                var pair=queue.take().get();files.put(pair.getKey(),pair.getValue());
                status.accept("已校验 "+i+" / "+changes.size()+"    ·    "+pair.getKey().file().name());
            }
        }catch(ExecutionException ex){
            if(ex.getCause() instanceof IOException cause)throw cause;
            throw ex;
        }finally{pool.shutdownNow();}
        return files;
    }
    private static void verifyMods(Map<Change,Path> files)throws Exception{
        if(files.keySet().stream().noneMatch(c->c.file().kind()==0&&!c.reuse()))return;
        Management.checkFolder(root,game.resolve("mods"));
        var existing=new HashMap<String,List<Path>>();
        for(Path path:Library.modPaths())try{
            existing.computeIfAbsent(modId(path),x->new ArrayList<>()).add(path);
        }catch(Exception ignored){}
        var seen=new HashSet<String>();
        for(var e:files.entrySet()){
            var c=e.getKey();
            if(c.file().kind()!=0||c.reuse())continue;
            String key=modId(e.getValue());
            if(key.equals("mclg_look")||!seen.add(key))throw new IOException("模组 ID 冲突 · "+key);
            if(c.old()!=null&&!key.equals(modId(c.old().path())))throw new IOException("模组 ID 已改变，请手动检查 · "+c.old().name());
            for(Path local:existing.getOrDefault(key,List.of())){
                if(c.old()!=null&&local.equals(c.old().path()))continue;
                if(c.old()==null&&local.equals(c.target())&&valid(local,c.file().hash()))continue;
                throw new IOException("已存在同 ID 模组，请先在模组管理核对 · "+local.getFileName());
            }
        }
    }
    private record Replace(Local original,Path target,Path staged){}
    private static String renameSelection(String line,Map<String,String> names,boolean shader)throws IOException{
        if(shader){
            if(!line.matches("^\\s*shaderPack\\s*[:=].*"))return line;
            var props=new Properties();props.load(new StringReader(line));
            var next=names.get(props.getProperty("shaderPack"));
            if(next==null)return line;
            props.setProperty("shaderPack",next);
            var bytes=new ByteArrayOutputStream();props.store(bytes,null);
            return bytes.toString(java.nio.charset.StandardCharsets.ISO_8859_1).lines()
                .filter(s->s.startsWith("shaderPack=")).findFirst().orElseThrow();
        }
        if(!line.startsWith("resourcePacks:")&&!line.startsWith("incompatibleResourcePacks:"))return line;
        int split=line.indexOf(':')+1;
        var refs=JsonParser.parseString(line.substring(split)).getAsJsonArray();
        boolean changed=false;
        for(int i=0;i<refs.size();i++){
            String ref=refs.get(i).getAsString(),prefix=ref.startsWith("file/")?"file/":"";
            String next=names.get(ref.substring(prefix.length()));
            if(next!=null){refs.set(i,new JsonPrimitive(prefix+next));changed=true;}
        }
        return changed?line.substring(0,split)+refs:line;
    }
    private static void stageConfig(Path config,Map<String,String> names,boolean shader,Path dir,
                                    List<Replace> work,List<Path> temps)throws Exception{
        if(names.isEmpty()||!Files.exists(config,NOFOLLOW_LINKS))return;
        Management.checkFolder(root,config);
        var prev=new Local(config,true,sha(config));
        String content=Files.readString(config);
        String[] lines=content.split("\n",-1);
        for(int i=0;i<lines.length;i++){
            String suffix=lines[i].endsWith("\r")?"\r":"";
            lines[i]=renameSelection(lines[i].substring(0,lines[i].length()-suffix.length()),names,shader)+suffix;
        }
        String newText=String.join("\n",lines);
        if(content.equals(newText))return;
        Path temp=Files.createTempFile(dir,"config-",".tmp");temps.add(temp);
        Files.writeString(temp,newText);
        work.add(new Replace(prev,config,temp));
    }
    private static void commit(List<Replace> work,Path backup)throws Exception{
        var moved=new LinkedHashMap<Path,Path>();
        var added=new ArrayList<Path>();
        try{
            for(var entry:work){
                Management.checkFolder(root,entry.target().getParent());
                if(entry.original()!=null){
                    verifyOld(entry.original());
                    Path src=entry.original().path(),saved=backup.resolve(game.relativize(src));
                    Files.createDirectories(saved.getParent());Files.move(src,saved);moved.put(src,saved);
                }
                Files.createDirectories(entry.target().getParent());
                Files.move(entry.staged(),entry.target());
                added.add(entry.target());
            }
        }catch(Exception error){
            for(var path:added)try{Files.deleteIfExists(path);}catch(IOException ex){error.addSuppressed(ex);}
            for(var e:moved.entrySet())try{Files.move(e.getValue(),e.getKey());}catch(IOException ex){error.addSuppressed(ex);}
            if(error.getSuppressed().length>0)
                throw new IOException("恢复部分文件失败，请检查原文件备份 "+backup,error);
            throw error;
        }
    }
    static int install(Scan scan,List<Offer> selected,Consumer<String> status)throws Exception{
        scan.verify();
        var changes=merge(scan,selected);
        if(changes.isEmpty())return 0;
        var sources=prepare(changes,status);
        scan.verify();
        verifyMods(sources);
        Path store=root.resolve("resource-backups");
        Management.checkFolder(root,store);
        Path backup=Files.createTempDirectory(Files.createDirectories(store),"update-");
        var work=new ArrayList<Replace>();var temps=new ArrayList<Path>();
        var shaders=new HashMap<String,String>();var packs=new HashMap<String,String>();
        var targets=new HashSet<String>();
        try{
            for(var c:changes){
                if(c.reuse())continue;
                var d=c.file();var dest=c.target();
                Management.checkFolder(root,dest.getParent());
                if(!targets.add(dest.toString().toLowerCase(Locale.ROOT)))throw new IOException("更新文件重名 · "+d.name());
                if(Files.exists(dest,NOFOLLOW_LINKS)&&(c.old()==null||!dest.equals(c.old().path()))){
                    if(c.old()==null&&valid(dest,d.hash()))continue;
                    throw new IOException("同名文件已存在，未覆盖 · "+dest.getFileName());
                }
                var opposite=new Change(c.project(),c.old(),d,!c.enable()).target();
                Management.checkFolder(root,opposite.getParent());
                if(Files.exists(opposite,NOFOLLOW_LINKS))throw new IOException("另一个启停状态已有同名文件 · "+d.name());
                Path tmp=Files.createTempFile(backup,"resource-",".tmp");temps.add(tmp);
                try(var in=Files.newInputStream(sources.get(c),NOFOLLOW_LINKS);var out=Files.newOutputStream(tmp)){
                    if(!transfer(in,out,d.hash()))throw new IOException("暂存文件校验失败 · "+d.name());
                }
                work.add(new Replace(c.old(),dest,tmp));
                if(c.old()!=null&&c.enable()&&!c.old().name().equals(d.name())&&d.kind()!=0)
                    (d.kind()==1?shaders:packs).put(c.old().name(),d.name());
            }
            int count=work.size();
            stageConfig(game.resolve("options.txt"),packs,false,backup,work,temps);
            for(String name:List.of("iris.properties","oculus.properties"))
                stageConfig(game.resolve("config").resolve(name),shaders,true,backup,work,temps);
            status.accept("正在备份旧文件并安装更新…");
            scan.verify();
            for(var c:changes)if(c.reuse())verifyOld(c.old());
            commit(work,backup);
            return count;
        }finally{
            for(var f:temps)try{Files.deleteIfExists(f);}catch(IOException ignored){}
            try{Files.deleteIfExists(backup);}catch(IOException ignored){}
        }
    }
}
