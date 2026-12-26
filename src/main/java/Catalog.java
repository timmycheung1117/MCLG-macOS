import com.google.gson.*;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import javax.imageio.*;
import static java.nio.charset.StandardCharsets.UTF_8;

class Catalog extends Engine {
    static final String[] types={"mod","shader","resourcepack"};
    static final String[] dirs={"mods","shaderpacks","resourcepacks"};
    static String enc(String str){return URLEncoder.encode(str,UTF_8);}
    // Cache only project/version metadata briefly. Search and failed responses stay uncached.
    private record Answer(long at,JsonElement value){}
    private static final Map<String,Answer> recent=Collections.synchronizedMap(new LinkedHashMap<>(32,.75f,true){
        protected boolean removeEldestEntry(Map.Entry<String,Answer> e){return size()>32;}
    });
    static JsonElement api(String endpoint)throws Exception{
        boolean keep=endpoint.startsWith("version/")||endpoint.startsWith("project/")&&!endpoint.contains("?loaders=");
        var saved=keep?recent.get(endpoint):null;
        if(saved!=null&&System.nanoTime()-saved.at()<TimeUnit.MINUTES.toNanos(2))return saved.value();
        try(var in=Transfers.json("https://api.modrinth.com/v2/"+endpoint)){
            var value=JsonParser.parseReader(new InputStreamReader(in,UTF_8));
            if(keep&&(value.isJsonObject()||value.isJsonArray()&&value.getAsJsonArray().size()<600))
                recent.put(endpoint,new Answer(System.nanoTime(),value));
            return value;
        }
    }
    record Hit(String id,String title,String author,String desc,String icon){
        public String toString(){return title+"     ·     "+author;}
    }
    static List<Hit> search(int kind,String query)throws Exception{
        return search(kind,query,0);
    }
    static List<Hit> search(int kind,String query,int page)throws Exception{
        if(kind==0&&Loaders.type(mc).equals("vanilla"))return List.of();
        var facets=new ArrayList<List<String>>();
        facets.add(List.of("project_type:"+(kind==3?"modpack":types[kind])));
        if(kind!=3&&(kind!=0||query.isBlank()))facets.add(List.of("versions:"+Loaders.version(mc)));
        if(kind==0){facets.add(List.of("categories:"+loader(kind)));facets.add(List.of("client_side!=unsupported"));}
        if(kind==3)facets.add(List.of("client_side!=unsupported"));
        if(kind==1)facets.add(List.of("categories:iris"));
        var list=new ArrayList<Hit>();
        var result=api("search?limit=50&offset="+(page*50)+"&query="+enc(query)+"&facets="+enc(new Gson().toJson(facets)));
        for(var item:result.getAsJsonObject().getAsJsonArray("hits")){
            var o=item.getAsJsonObject();
            list.add(new Hit(s(o,"project_id"),s(o,"title"),s(o,"author"),s(o,"description"),o.has("icon_url")&&!o.get("icon_url").isJsonNull()?s(o,"icon_url"):""));
        }
        return list;
    }
    static void check(Path file,int kind)throws Exception{
        try(var zip=new ZipFile(file.toFile())){
            if(kind==0){
                if(Loaders.type(mc).equals("vanilla"))throw new IOException("原版不加载模组，请先选择带加载器的版本");
                if(Loaders.external(mc)){forgeInfo(zip);return;}
                var entry=zip.getEntry("fabric.mod.json");
                if(entry==null)throw new IOException("仅接受含 fabric.mod.json 的 Fabric 模组");
                try(var in=zip.getInputStream(entry)){
                    var m=JsonParser.parseReader(new InputStreamReader(in,UTF_8)).getAsJsonObject();
                    if(!m.has("id")||!m.has("version")||"server".equals(m.has("environment")?s(m,"environment"):""))
                        throw new IOException("缺少模组信息或仅支持服务端");
                }
            }else if(kind==1?zip.stream().noneMatch(e->e.getName().startsWith("shaders/")):zip.getEntry("pack.mcmeta")==null)
                throw new IOException(kind==1?"ZIP 根目录缺少 shaders 文件夹":"ZIP 根目录缺少 pack.mcmeta");
        }
    }
    static Path install(Path file,String name,int kind)throws Exception{
        if(!Path.of(name).getFileName().toString().equals(name)||!name.toLowerCase(Locale.ROOT).endsWith(kind==0?".jar":".zip"))
            throw new IOException("请使用 "+(kind==0?"JAR 模组":"ZIP 压缩包"));
        check(file,kind);
        Management.checkFolder(root,game.resolve(dirs[kind]));
        var dest=Files.createDirectories(game.resolve(dirs[kind])).resolve(name);
        if(Files.isSymbolicLink(dest))throw new IOException("不覆盖链接文件 "+name);
        if(kind>0&&Files.exists(Management.location(game,kind,false).resolve(name)))throw new IOException("文件已停用，请在管理页面恢复");
        if(kind==0&&Files.exists(dest.resolveSibling(name+".disabled")))throw new IOException("模组已停用，请在模组管理中开启");
        if(kind==0&&name.equalsIgnoreCase("mclg-local-look.jar"))throw new IOException("此文件名由角色外观使用");
        if(Files.exists(dest)){
            if(Files.mismatch(dest,file)==-1)return dest;
            throw new IOException("存在同名文件，请先移走旧文件 "+name);
        }
        Path tmp=Files.createTempFile(dest.getParent(),".mclg-",".part");
        try{
            Files.copy(file,tmp,StandardCopyOption.REPLACE_EXISTING);
            return Files.move(tmp,dest);
        }finally{Files.deleteIfExists(tmp);}
    }
    record ReleaseFile(JsonObject data){
        String id(){return s(data,"id");}
        String date(){return s(data,"date_published");}
        String title(){return s(data,"version_number");}
        String tags(String key){
            var join=new StringJoiner(", ");
            for(var value:data.getAsJsonArray(key))join.add(value.getAsString());
            return join.toString();
        }
        long size(int kind){
            if(kind==3){
                var archive=Modpacks.archive(data);
                return archive==null?-1:sizeOf(archive,"size");
            }
            var file=selectedFile(data,kind);
            return file==null?-1:sizeOf(file,"size");
        }
        boolean hasRequired(){
            if(data.has("dependencies"))for(var e:data.getAsJsonArray("dependencies"))
                if("required".equals(optional(e.getAsJsonObject(),"dependency_type")))return true;
            return false;
        }
        String info(){return date().substring(0,10)+"    ·    "+s(data,"version_type")+"    ·    "+s(data,"name");}
    }
    static String loader(int k){return new String[]{Loaders.type(mc),"iris","minecraft"}[k];}
    static boolean fits(JsonObject v,int k){
        if(k==3)return Modpacks.archive(v)!=null;
        if(!contains(v.getAsJsonArray("game_versions"),Loaders.version(mc))||!contains(v.getAsJsonArray("loaders"),loader(k)))return false;
        for(var f:v.getAsJsonArray("files"))if(s(f.getAsJsonObject(),"filename").endsWith(k==0?".jar":".zip"))return true;
        return false;
    }
    interface Source {
        JsonElement load(String endpoint)throws Exception;
        default JsonObject latest(String project,int kind){return null;}
        default JsonObject metadata(String type,String id){return null;}
    }
    static List<ReleaseFile> history(String id,int k)throws Exception{
        return history(id,k,Catalog::api,true);
    }
    static List<ReleaseFile> history(String id,int k,Source source,boolean allowPreview)throws Exception{
        var array=source.load("project/"+enc(id)+"/version"+(k==3?"":"?game_versions="+enc("[\""+Loaders.version(mc)+"\"]")+"&loaders="+enc("[\""+loader(k)+"\"]"))).getAsJsonArray();
        var list=new ArrayList<ReleaseFile>();
        for(var x:array)if(fits(x.getAsJsonObject(),k))list.add(new ReleaseFile(x.getAsJsonObject()));
        list.sort(Comparator.comparing((ReleaseFile r)->java.time.Instant.parse(r.date())).reversed());
        if(list.isEmpty()&&allowPreview&&k==0){
            var all=source.load("project/"+enc(id)+"/version?loaders="+enc("[\""+loader(k)+"\"]")).getAsJsonArray();
            for(var item:all){
                var v=item.getAsJsonObject();
                if(contains(v.getAsJsonArray("loaders"),loader(k)))list.add(new ReleaseFile(v));
            }
            list.sort(Comparator.comparing((ReleaseFile r)->java.time.Instant.parse(r.date())).reversed());
            if(!list.isEmpty())return List.of(list.get(0));
        }
        if(list.isEmpty()&&k==3)throw new IOException("没有可下载的 .mrpack 文件");
        if(list.isEmpty())throw new Incompatible("没有适配 "+mc+" 的版本 • "+id);
        return list;
    }
    record Download(String name,String url,String hash,int kind,String version,long size){
        Download(String name,String url,String hash,int kind,String version){this(name,url,hash,kind,version,-1);}
        Path target(){return game.resolve(dirs[kind]).resolve(name);}
        void validate()throws IOException{
            if(name.isBlank()||!Path.of(name).getFileName().toString().equals(name)||name.contains("\\")||
                name.chars().anyMatch(Character::isISOControl)||!name.endsWith(kind==0?".jar":".zip")||
                name.equalsIgnoreCase("mclg-local-look.jar"))throw new IOException("无效的文件名");
            var uri=URI.create(url);
            if(!"cdn.modrinth.com".equals(uri.getHost())||!"https".equals(uri.getScheme())||
                uri.getUserInfo()!=null||uri.getPort()!=-1||!hash.matches("[0-9a-f]{128}"))
                throw new IOException("下载来源或校验值无效");
        }
        Path fetch()throws Exception{
            validate();
            Management.checkFolder(root,target().getParent());
            Path p=target();
            if(!valid(p,hash)){
                if(kind!=0){
                    var disabled=Management.location(game,kind,false).resolve(name);
                    Management.checkFolder(root,disabled.getParent());
                    if(Files.exists(disabled,LinkOption.NOFOLLOW_LINKS)){
                        if(!valid(disabled,hash))throw new IOException("停用区存在不同内容的同名文件，请先处理 "+name);
                        check(disabled,kind);
                        DownloadProgress.finish(hash);return disabled;
                    }
                }
                p=new FileTask("downloads/"+hash,url,hash,size).fetch();
            }
            check(p,kind);DownloadProgress.finish(hash);return p;
        }
    }
    static boolean contains(JsonArray a,String str){return a.contains(new JsonPrimitive(str));}
    static String optional(JsonObject d,String key){return d.has(key)&&!d.get(key).isJsonNull()?s(d,key):null;}
    static final String IRIS="YL57xq9U";
    static final String[] labels={"模组","光影","资源包"};
    static String id(String text)throws IOException{
        if(text==null||!text.matches("[A-Za-z0-9_-]{1,80}"))throw new IOException("前置项目或版本标识无效");
        return text;
    }
    private static final class Incompatible extends IOException {
        Incompatible(String message){super(message);}
    }
    private static Download file(JsonObject v,int k)throws IOException{
        if(!fits(v,k))throw new Incompatible("前置版本不兼容 "+Loaders.display(mc)+" · "+s(v,"name"));
        JsonObject file=selectedFile(v,k);
        if(file==null)throw new IOException("未找到可用文件");
        var result=new Download(s(file,"filename"),s(file,"url"),s(file.getAsJsonObject("hashes"),"sha512"),k,id(s(v,"id")),sizeOf(file,"size"));
        result.validate();
        return result;
    }
    private static JsonObject selectedFile(JsonObject v,int k){
        JsonObject file=null;
        for(var x:v.getAsJsonArray("files")){
            var o=x.getAsJsonObject();
            if(s(o,"filename").endsWith(k==0?".jar":".zip")){
                file=o;if(o.get("primary").getAsBoolean())break;
            }
        }
        return file;
    }
    private static JsonObject compatible(String project,int kind,Source source)throws Exception{
        var resolved=source.latest(project,kind);
        if(resolved!=null)return resolved;
        var list=history(project,kind,source,false);
        return list.stream().filter(r->"release".equals(s(r.data(),"version_type"))).findFirst().orElse(list.get(0)).data();
    }
    static Map<String,JsonObject> lookup(Source source,String type,Set<String> keys)throws Exception{
        var ids=new LinkedHashSet<>(keys);
        var items=new HashMap<String,JsonObject>();
        for(String key:keys){
            var cached=source.metadata(type,key);
            if(cached!=null){items.put(key,cached);ids.remove(key);}
        }
        if(ids.isEmpty())return items;
        if(ids.size()==1){
            var v=source.load(type+"/"+ids.iterator().next()).getAsJsonObject();
            items.put(s(v,"id"),v);
        }else{
            var rows=source.load(type+"s?ids="+enc(new Gson().toJson(ids))).getAsJsonArray();
            for(var x:rows){var v=x.getAsJsonObject();items.put(s(v,"id"),v);}
        }
        for(String key:ids)if(!items.containsKey(key))throw new IOException("找不到必需前置 · "+key);
        return items;
    }
    private static void require(Map<String,String> requests,String project,String exact)throws IOException{
        String existing=requests.get(project);
        if(existing!=null&&exact!=null&&!existing.equals(exact))throw new IOException("前置版本冲突 · "+project);
        requests.put(project,existing!=null?existing:exact);
    }
    static void plan(JsonObject root,int k,Map<String,Download> files)throws Exception{
        plan(root,k,files,Catalog::api);
    }
    // Breadth-first so siblings can share metadata requests. Wait only on the coordinator,
    // never from a pool worker, including for cycles and long dependency chains.
    static void plan(JsonObject root,int k,Map<String,Download> files,Source source)throws Exception{
        String rootId=id(s(root,"project_id"));
        files.put(rootId,file(root,k));
        List<JsonObject> level=List.of(root);
        var pool=Executors.newFixedThreadPool(5);
        try{
            while(!level.isEmpty()){
                var requests=new LinkedHashMap<String,String>();
                var pinned=new LinkedHashSet<String>();
                var versionOnly=new LinkedHashSet<String>();
                for(var row:level){
                    if(!row.has("dependencies"))continue;
                    for(var x:row.getAsJsonArray("dependencies")){
                        var d=x.getAsJsonObject();
                        if(!"required".equals(s(d,"dependency_type")))continue;
                        String project=optional(d,"project_id"),exact=optional(d,"version_id");
                        if(project==null&&exact==null)throw new IOException("必需前置缺少下载地址，请查看项目说明 · "+Objects.toString(optional(d,"file_name"),s(row,"name")));
                        if(exact!=null)id(exact);
                        if(project==null)versionOnly.add(exact);
                        else if(files.containsKey(id(project))){
                            if(exact!=null&&!exact.equals(files.get(project).version()))throw new IOException("前置版本冲突 · "+project);
                            continue;
                        }else require(requests,project,exact);
                        if(exact!=null)pinned.add(exact);
                        if(requests.size()>40||pinned.size()>40)throw new IOException("前置过多，单次最多安装 40 个文件");
                    }
                }
                if(requests.isEmpty()&&versionOnly.isEmpty())break;
                var projectIds=new LinkedHashSet<>(requests.keySet());
                var projects=pool.submit(()->lookup(source,"project",projectIds));
                var versions=pool.submit(()->lookup(source,"version",pinned)).get();
                var extra=new LinkedHashSet<String>();
                for(String exact:versionOnly){
                    String project=id(s(versions.get(exact),"project_id"));
                    if(files.containsKey(project)){
                        if(!exact.equals(files.get(project).version()))throw new IOException("前置版本冲突 · "+project);
                        continue;
                    }
                    require(requests,project,exact);
                    if(!projectIds.contains(project))extra.add(project);
                }
                if(files.size()+requests.size()>40)throw new IOException("前置过多，单次最多安装 40 个文件");
                var info=projects.get();
                info.putAll(lookup(source,"project",extra));
                var kinds=new HashMap<String,Integer>();
                var futures=new LinkedHashMap<String,Future<JsonObject>>();
                for(var entry:requests.entrySet()){
                    String key=entry.getKey(),exact=entry.getValue();
                    var meta=info.get(key);
                    int type=Arrays.asList(types).indexOf(s(meta,"project_type"));
                    if(type<0||"unsupported".equals(optional(meta,"client_side")))
                        throw new IOException("不支持自动安装此客户端前置 · "+s(meta,"title"));
                    if(type==0&&Loaders.type(mc).equals("vanilla"))
                        throw new IOException("此资源依赖模组 "+s(meta,"title")+"，请先切换到带加载器的实例。");
                    kinds.put(key,type);
                    futures.put(key,pool.submit(()->exact==null?compatible(key,type,source):versions.get(exact)));
                }
                level=new ArrayList<>();
                for(var entry:futures.entrySet()){
                    JsonObject next;
                    try{next=entry.getValue().get();}
                    catch(ExecutionException e){
                        if(e.getCause() instanceof Incompatible bad)throw bad;
                        throw e;
                    }
                    if(!entry.getKey().equals(s(next,"project_id")))throw new IOException("前置项目不匹配");
                    files.put(entry.getKey(),file(next,kinds.get(entry.getKey())));
                    level.add(next);
                }
            }
        }finally{pool.shutdownNow();}
    }
    // Keep every pinned dependency intact. If the publisher lists an incompatible
    // pin, offer an earlier complete release only after a separate user decision.
    static String resolveSelection(JsonObject selected,int k,Map<String,Download> files,Source source)throws Exception{
        var attempt=new LinkedHashMap<>(files);
        try{plan(selected,k,attempt,source);files.putAll(attempt);return "";}
        catch(Incompatible bad){
            if(!fits(selected,k))throw bad;
            String project=id(s(selected,"project_id"));
            var date=java.time.Instant.parse(s(selected,"date_published"));
            int tried=0;
            for(var alt:history(project,k,source,false)){
                if(!project.equals(s(alt.data(),"project_id"))||!java.time.Instant.parse(alt.date()).isBefore(date)
                        ||!"release".equals(s(alt.data(),"version_type")))continue;
                if(++tried>8)break;
                attempt=new LinkedHashMap<>(files);
                try{plan(alt.data(),k,attempt,source);}
                catch(Incompatible incompatible){continue;}
                files.putAll(attempt);
                return "所选 "+s(selected,"version_number")+" 的前置不兼容，是否改装 "+alt.title()+"？";
            }
            throw bad;
        }
    }
    record Proposal(List<Download> required,List<Download> suggested,String note){
        List<Download> pick(boolean includeSuggested){
            var all=new ArrayList<>(required);
            if(includeSuggested)all.addAll(suggested);
            return List.copyOf(all);
        }
    }
    static Proposal proposal(JsonObject root,int k,Source source)throws Exception{
        var files=new LinkedHashMap<String,Download>();
        String notice=resolveSelection(root,k,files,source);
        var required=List.copyOf(files.values());
        var none=new Proposal(required,List.of(),notice);
        if(k!=1||files.containsKey(IRIS))return none;
        // Iris is a loader tag, frequently absent from a shader's required dependencies.
        // Never label this suggestion as author-required or replace an active provider.
        for(var path:Library.modPaths()){
            if(path.toString().endsWith(".disabled"))continue;
            try{if(Set.of("iris","oculus","optifine").contains(modId(path)))return none;}
            catch(Exception ignored){}
        }
        if(Set.of("fabric","neoforge").contains(Loaders.type(mc)))try{
            var iris=compatible(IRIS,0,source);
            if(!IRIS.equals(s(iris,"project_id")))throw new IOException("Iris 项目不匹配");
            resolveSelection(iris,0,files,source);
            return new Proposal(required,List.copyOf(files.values()).subList(required.size(),files.size()),notice);
        }catch(InterruptedException e){throw e;}
        catch(Exception ignored){/* A missing optional loader must not block the shader ZIP. */}
        return new Proposal(required,List.of(),notice+(notice.isEmpty()?"":"\n")+"未找到可一并安装的 Iris，请另行确认已装兼容的光影加载模组。");
    }
    static String field(String text,String key,String fallback){
        var m=java.util.regex.Pattern.compile("(?m)^\\s*"+key+"\\s*=\\s*[\"']([^\"'\\r\\n]+)").matcher(text);
        return m.find()?m.group(1):fallback;
    }
    static String[] forgeInfo(ZipFile z)throws Exception{
        boolean neo=Loaders.type(mc).equals("neoforge");
        var entry=z.getEntry(neo?"META-INF/neoforge.mods.toml":"META-INF/mods.toml");
        if(entry==null&&neo&&Loaders.version(mc).startsWith("1.20"))entry=z.getEntry("META-INF/mods.toml");
        if(entry==null)throw new IOException("未找到 "+Loaders.label(mc)+" 模组描述文件");
        try(var in=z.getInputStream(entry)){
            String text=new String(in.readNBytes(512*1024),UTF_8);
            String id=field(text,"modId","");
            if(!id.matches("[a-z][a-z0-9_]+"))throw new IOException("模组 ID 无效");
            String ver=field(text,"version","");
            if(ver.startsWith("$"))ver=z.getName().substring(z.getName().lastIndexOf('/')+1);
            return new String[]{id,field(text,"displayName",id),ver,field(text,"logoFile","")};
        }
    }
    static String modId(Path p)throws Exception{
        try(var z=new ZipFile(p.toFile())){
            if(Loaders.external(mc))return forgeInfo(z)[0];
            try(var in=z.getInputStream(z.getEntry("fabric.mod.json"))){
                return s(JsonParser.parseReader(new InputStreamReader(in,UTF_8)).getAsJsonObject(),"id");
            }
        }
    }
    static int batch(Collection<Download> downloads)throws Exception{
        return batch(downloads,text->{});
    }
    static int batch(Collection<Download> downloads,Consumer<String> status)throws Exception{
        if(downloads.isEmpty())return 0;
        Management.ensureStopped(mc);
        var targets=new HashSet<String>();
        for(var d:downloads){
            d.validate();
            if(!targets.add(d.target().toString().toLowerCase(Locale.ROOT)))throw new IOException("下载文件重名 · "+d.name());
        }
        var pool=Executors.newFixedThreadPool(Math.min(24,downloads.size()));
        var ready=new HashMap<Download,Path>();
        var old=new HashMap<String,List<Path>>();
        try{
            var jobs=new ExecutorCompletionService<Map.Entry<Download,Path>>(pool);
            downloads.forEach(d->DownloadProgress.plan(d.hash(),d.size()));
            for(var d:downloads.stream().sorted(Comparator.comparingLong(Download::size).reversed()).toList())jobs.submit(()->Map.entry(d,d.fetch()));
            for(int i=1;i<=downloads.size();i++){
                var result=jobs.take().get();
                ready.put(result.getKey(),result.getValue());
                status.accept("已校验 "+i+" / "+downloads.size()+"    ·    "+result.getKey().name());
            }
        }finally{pool.shutdownNow();}
        DownloadWorker.commit();
        Management.ensureStopped(mc);
        status.accept("正在安装到 "+Loaders.display(mc)+"…");
        // Scan only after taking the install lock so a concurrent job cannot leave stale paths.
        if(downloads.stream().anyMatch(d->d.kind()==0)){
            Management.checkFolder(root,game.resolve("mods"));
            for(var path:Library.modPaths())try{
                old.computeIfAbsent(modId(path),t->new ArrayList<>()).add(path);
            }catch(Exception ignored){}
        }
        var moved=new LinkedHashMap<Path,Path>();var added=new ArrayList<Path>();
        var seen=new HashSet<String>();
        try{
            for(var d:downloads){
                var source=ready.get(d);
                if(d.kind()!=0&&source.equals(Management.location(game,d.kind(),false).resolve(d.name()))){
                    Files.createDirectories(d.target().getParent());
                    Files.move(source,d.target());moved.put(source,d.target());
                    continue;
                }
                if(d.kind()==0){
                    String id=modId(source);
                    if(!seen.add(id)||id.equals("mclg_look"))throw new IOException("模组 ID 冲突 • "+id);
                    var matches=old.getOrDefault(id,List.of());
                    if(matches.size()==1&&matches.get(0).toString().endsWith(".jar")&&Files.mismatch(matches.get(0),source)==-1)continue;
                    for(var p:matches){
                        if(p.equals(source))continue;
                        Management.checkFolder(root,root.resolve("mod-backups"));
                        var dest=Files.createDirectories(root.resolve("mod-backups")).resolve(UUID.randomUUID()+"-"+p.getFileName());
                        Files.move(p,dest);moved.put(p,dest);
                    }
                }
                var path=d.target();
                if(path.equals(source))continue;
                boolean exists=Files.exists(path,LinkOption.NOFOLLOW_LINKS);
                var dest=install(source,d.name(),d.kind());
                if(!exists)added.add(dest);
            }
            return added.size()+(int)moved.keySet().stream().filter(p->p.startsWith(game.resolve(".mclg-disabled"))).count();
        }catch(Exception ex){
            for(var p:added)try{Files.deleteIfExists(p);}catch(IOException err){ex.addSuppressed(err);}
            for(var e:moved.entrySet())try{Files.move(e.getValue(),e.getKey());}catch(IOException err){ex.addSuppressed(err);}
            throw ex;
        }
    }
    static void png(Path file,boolean cape)throws Exception{
        try(var input=ImageIO.createImageInputStream(file.toFile())){
            var reader=ImageIO.getImageReadersByFormatName("PNG").next();
            try{
                reader.setInput(input);
                if(reader.getWidth(0)!=64||reader.getHeight(0)!=(cape?32:64))throw new IOException(cape?"披风需为 64×32 PNG":"皮肤需为 64×64 PNG");
                var image=reader.read(0);
                ImageIO.write(image,"png",Files.createDirectories(game.resolve("looks")).resolve(cape?"cape.png":"skin.png").toFile());
            }finally{reader.dispose();}
        }
    }
}
