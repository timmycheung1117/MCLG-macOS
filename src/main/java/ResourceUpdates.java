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
    private static class RateLimit extends IOException{
        RateLimit(){super("Modrinth 请求频繁，请稍后重试。");}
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
                .header("User-Agent",USER_AGENT).header("Content-Type","application/json").header("Accept-Encoding","gzip")
                .timeout(Duration.ofSeconds(45)).POST(HttpRequest.BodyPublishers.ofString(body.toString())).build();
            var res=http.send(request,HttpResponse.BodyHandlers.ofByteArray());
            if(res.statusCode()==429)throw new RateLimit();
            if(res.statusCode()!=200)throw new IOException("Modrinth 检测更新失败，HTTP "+res.statusCode()+"。请稍后重试。");
            var raw=new ByteArrayInputStream(res.body());
            boolean gzip="gzip".equalsIgnoreCase(res.headers().firstValue("Content-Encoding").orElse(""));
            try(var input=gzip?new java.util.zip.GZIPInputStream(raw):raw){
                return JsonParser.parseReader(new InputStreamReader(input,UTF_8)).getAsJsonObject();
            }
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
    record Scan(String instance,Path directory,int kind,int checked,List<Offer> offers,List<String> skipped,List<String> details){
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
        var pathsToHash=new LinkedHashMap<Path,Boolean>();
        for(boolean enabled:new boolean[]{true,false}){
            if(!enabled&&kind==0)break;
            Path dir=kind==0?game.resolve(dirs[0]):Management.location(game,kind,enabled);
            Management.checkFolder(root,dir);
            if(!Files.isDirectory(dir,NOFOLLOW_LINKS))continue;
            try(var paths=Files.list(dir)){
                for(var p:paths.sorted().toList()){
                    String n=p.getFileName().toString().toLowerCase(Locale.ROOT);
                    if(Files.isSymbolicLink(p)||n.startsWith("._")||kind!=0&&n.startsWith("."))continue;
                    if(kind==0){
                        if(!n.matches(".+\\.jar(\\.disabled)?")||n.matches("mclg-local-look\\.jar(\\.disabled)?"))continue;
                    }else if(Files.isDirectory(p,NOFOLLOW_LINKS)){
                        if(Management.packFile(p,kind))skipped.add(p.getFileName()+" · 文件夹需手动更新");
                        continue;
                    }else if(!n.endsWith(".zip"))continue;
                    if(!Files.isRegularFile(p,NOFOLLOW_LINKS))continue;
                    pathsToHash.put(p,enabled&&!n.endsWith(".disabled"));
                }
            }
        }
        var pool=Executors.newFixedThreadPool(Math.min(6,Runtime.getRuntime().availableProcessors()));
        try{
            var jobs=new LinkedHashMap<Path,Future<Local>>();
            pathsToHash.forEach((path,on)->jobs.put(path,pool.submit(()->new Local(path,on,scanHash(path)))));
            int count=0;
            for(var entry:jobs.entrySet()){
                if(count++%10==0)status.accept("正在识别"+labels[kind]+"文件   ·   "+count+" / "+jobs.size());
                try{found.add(entry.getValue().get());}
                catch(ExecutionException unreadable){
                    if(!(unreadable.getCause() instanceof IOException))throw unreadable;
                    skipped.add(entry.getKey().getFileName()+" · 文件不可读或已更改");
                }
            }
        }finally{pool.shutdownNow();}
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
    private record Batch(boolean latest,List<String> hashes,JsonObject data,String error){}
    private static Batch lookupBatch(Index index,List<String> hashes,int kind,boolean latest)throws Exception{
        try{return new Batch(latest,hashes,index.lookup(hashes,kind,latest),null);}
        catch(IOException e){
            if(!(e instanceof RateLimit)){
                try{return new Batch(latest,hashes,index.lookup(hashes,kind,latest),null);}
                catch(IOException retry){e=retry;}
            }
            return new Batch(latest,hashes,null,e instanceof RateLimit?e.getMessage():"查询失败，请重试");
        }
    }
    // Each scan shares identical dependency requests, including concurrent ones.
    // Never cache the set of updates across scans.
    private static final class Metadata implements Source {
        final Index index;
        final Semaphore slots=new Semaphore(6);
        final ConcurrentMap<String,FutureTask<JsonElement>> requests=new ConcurrentHashMap<>();
        final Map<String,JsonObject> releases=new HashMap<>();
        final Map<String,JsonObject> metadata=new ConcurrentHashMap<>();
        public JsonObject metadata(String type,String key){return metadata.get(type+"/"+key);}
        // Combine sibling lookups across every candidate update, not just one tree.
        void prefetch(ExecutorService pool,Set<String> projects,Set<String> versions)throws Exception{
            var tasks=new ArrayList<Callable<Void>>();
            for(String type:List.of("project","version")){
                var ids=List.copyOf(type.equals("project")?projects:versions);
                for(int i=0;i<ids.size();i+=40){
                    var batch=new LinkedHashSet<>(ids.subList(i,Math.min(i+40,ids.size())));
                    tasks.add(()->{
                        try{
                            var values=Catalog.lookup(this,type,batch);
                            for(var key:batch)metadata.put(type+"/"+key,values.get(key));
                        }catch(IOException unavailable){/* Resolve individually during planning. */}
                        return null;
                    });
                }
            }
            for(var job:pool.invokeAll(tasks))job.get();
        }
        final int kind;
        Metadata(Index index,int kind){this.index=index;this.kind=kind;}
        public JsonObject latest(String project,int type){return kind==type?releases.get(project):null;}
        public JsonElement load(String endpoint)throws Exception{
            var job=requests.computeIfAbsent(endpoint,key->new FutureTask<>(()->{
                slots.acquire();
                try{return index.load(key);}finally{slots.release();}
            }));
            job.run();
            try{return job.get();}
            catch(ExecutionException failure){
                if(failure.getCause() instanceof Exception cause)throw cause;
                throw failure;
            }
        }
    }
    private record Result(Offer offer,String message,boolean skipped){}
    static Scan check(int kind,Index index,Consumer<String> status)throws Exception{
        String instance=mc;Path where=game;
        Management.ensureStopped(instance);
        var skipped=new ArrayList<String>();var offers=new ArrayList<Offer>();
        var local=inventory(kind,skipped,status);
        var hashes=local.stream().map(Local::hash).distinct().toList();
        var current=new JsonObject();var updates=new JsonObject();
        var failed=new HashMap<String,String>();
        var pool=Executors.newFixedThreadPool(6);
        try{
            var batches=new ExecutorCompletionService<Batch>(pool);
            int count=0;
            for(int offset=0;offset<hashes.size();offset+=50){
                var slice=hashes.subList(offset,Math.min(offset+50,hashes.size()));
                for(boolean latest:new boolean[]{false,true}){
                    batches.submit(()->lookupBatch(index,slice,kind,latest));count++;
                }
            }
            for(int i=0;i<count;i++){
                status.accept("正在核对 "+local.size()+" 个"+labels[kind]+"文件    ·    批次 "+(i+1)+" / "+count);
                var batch=batches.take().get();
                if(batch.data()==null)batch.hashes().forEach(h->failed.put(h,batch.error()));
                else for(String hash:batch.hashes()){
                    var value=row(batch.data(),hash);
                    if(value!=null)(batch.latest()?updates:current).add(hash,value);
                }
            }
        }finally{pool.shutdownNow();}
        var known=new LinkedHashMap<String,Local>();var duplicates=new HashSet<String>();
        var source=new Metadata(index,kind);
        for(var entry:local){
            var old=row(current,entry.hash());
            if(failed.containsKey(entry.hash())){
                skipped.add(entry.name()+" · "+failed.get(entry.hash()));continue;
            }
            if(!containsFile(old,entry.hash())||optional(old,"project_id")==null){
                skipped.add(entry.name()+" · Modrinth 未识别");continue;
            }
            var key=s(old,"project_id");
            if(known.putIfAbsent(key,entry)!=null)duplicates.add(key);
            var next=row(updates,entry.hash());
            if(next!=null&&key.equals(optional(next,"project_id"))&&"release".equals(optional(next,"version_type"))
                &&fits(next,kind))source.releases.put(key,next);
        }
        var details=new ArrayList<String>();
        var plans=Executors.newFixedThreadPool(4);
        try{
            var projects=new LinkedHashSet<String>();var versions=new LinkedHashSet<String>();
            for(var row:source.releases.entrySet()){
                var candidate=row.getValue();
                var old=current.getAsJsonObject(known.get(row.getKey()).hash());
                if(!newer(old,candidate,kind)||!candidate.has("dependencies"))continue;
                for(var element:candidate.getAsJsonArray("dependencies")){
                    var dep=element.getAsJsonObject();
                    if(!"required".equals(optional(dep,"dependency_type")))continue;
                    try{
                        if(optional(dep,"project_id")!=null)projects.add(id(s(dep,"project_id")));
                        if(optional(dep,"version_id")!=null)versions.add(id(s(dep,"version_id")));
                    }catch(IOException invalid){/* Report this item in inspect. */}
                }
            }
            source.prefetch(plans,projects,versions);
            var queued=new ArrayList<Future<Result>>();
            for(var entry:local){
                var old=row(current,entry.hash());
                if(failed.containsKey(entry.hash())||!containsFile(old,entry.hash())||optional(old,"project_id")==null)continue;
                String key=s(old,"project_id");
                if(duplicates.contains(key)){skipped.add(entry.name()+" · 同一项目有多个文件，请先整理");continue;}
                queued.add(plans.submit(()->inspect(entry,key,kind,current,updates,known,duplicates,source)));
            }
            int count=0;
            for(var task:queued){
                var result=task.get();
                if(result.offer()!=null)offers.add(result.offer());
                (result.skipped()?skipped:details).add(result.message());
                count++;
                if(count%10==0||count==queued.size())status.accept("核对版本与前置   "+count+" / "+queued.size());
            }
        }finally{plans.shutdownNow();}
        return new Scan(instance,where,kind,local.size(),List.copyOf(offers),List.copyOf(skipped),List.copyOf(details));
    }
    private static Result inspect(Local entry,String key,int kind,JsonObject current,JsonObject updates,
                                  Map<String,Local> known,Set<String> duplicates,Source source)throws Exception{
        var old=row(current,entry.hash());var next=row(updates,entry.hash());
        String label=entry.name()+(entry.enabled()?"":"（已停用）")+" · ";
        try{
            if(next==null||!"release".equals(optional(next,"version_type"))||!fits(next,kind)){
                next=history(key,kind,source,false).stream().map(ReleaseFile::data)
                    .filter(v->"release".equals(optional(v,"version_type"))).findFirst().orElse(null);
            }
            if(next==null)return new Result(null,label+"没有适配此实例的正式版",true);
            if(!s(next,"project_id").equals(key)||!fits(next,kind))throw new IOException("项目或加载器不匹配");
            if(!newer(old,next,kind)||containsFile(next,entry.hash()))
                return new Result(null,label+s(old,"version_number")+" · 无新版本",false);
            var planned=new LinkedHashMap<String,Download>();
            String fallback=resolveSelection(next,kind,planned,source);
            Download main=planned.get(key);
            if(main==null)throw new IOException("更新项目不匹配");
            if(!fallback.isEmpty()){
                next=history(key,kind,source,false).stream().filter(r->r.id().equals(main.version()))
                    .findFirst().orElseThrow().data();
                if(!newer(old,next,kind)||main.hash().equals(entry.hash()))
                    return new Result(null,label+"新版本的前置不兼容，保留当前版本",true);
            }
            var files=new ArrayList<Change>();
            for(var e:planned.entrySet()){
                var d=e.getValue();
                if(duplicates.contains(e.getKey()))throw new IOException("前置有多个副本，请先整理");
                var installed=known.get(e.getKey());
                if(installed!=null&&d.kind()!=kind)throw new IOException("前置类别不匹配");
                if(installed!=null&&!e.getKey().equals(key)&&!installed.hash().equals(d.hash())){
                    var dep=row(updates,installed.hash());
                    if(dep==null||!d.version().equals(s(dep,"id")))dep=source.load("version/"+d.version()).getAsJsonObject();
                    if(!newer(row(current,installed.hash()),dep,d.kind())||!containsFile(dep,d.hash()))
                        throw new IOException("前置需要另一版本，不自动降级 · "+installed.name());
                }
                files.add(new Change(e.getKey(),installed,d,installed!=null?installed.enabled():entry.enabled()));
            }
            var offer=new Offer(s(old,"version_number"),s(next,"version_number"),List.copyOf(files));
            return new Result(offer,label+offer.current()+" → "+offer.next(),false);
        }catch(InterruptedException e){throw e;}
        catch(Exception ex){
            while(ex instanceof ExecutionException&&ex.getCause() instanceof Exception inner)ex=inner;
            return new Result(null,label+Objects.toString(ex.getMessage(),"未能检查此版本"),true);
        }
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
        var pool=Executors.newFixedThreadPool(Math.min(24,changes.size()));
        try{
            var queue=new ExecutorCompletionService<Map.Entry<Change,Path>>(pool);
            for(var c:changes)if(!c.reuse())DownloadProgress.plan(c.file().hash(),c.file().size());
            for(var change:changes.stream().sorted(Comparator.comparingLong((Change c)->c.file().size()).reversed()).toList())queue.submit(()->Map.entry(change,fetch(change)));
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
        DownloadWorker.commit();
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
