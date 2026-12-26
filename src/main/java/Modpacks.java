import com.google.gson.*;
import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import java.util.zip.*;
import static java.nio.charset.StandardCharsets.UTF_8;

final class Modpacks extends Engine {
    static boolean isPack(String id){return id.contains("+");}
    record Info(String title,String version){}
    private static final Map<String,Info> names=new ConcurrentHashMap<>();
    static Info info(String id){
        return names.computeIfAbsent(id,key->{
            try{
                var data=new Gson().fromJson(Files.readString(Versions.directory(key).resolve("pack.json")),Info.class);
                if(data.title()!=null&&data.version()!=null)return data;
            }catch(Exception ignored){}
            return new Info("整合包","");
        });
    }
    static String caption(String id){return "#"+id.substring(id.indexOf('+')+1)+" "+info(id).title();}
    static JsonObject archive(JsonObject version){
        JsonObject file=null;
        for(var entry:version.getAsJsonArray("files")){
            var item=entry.getAsJsonObject();
            if(s(item,"filename").toLowerCase(Locale.ROOT).endsWith(".mrpack")){
                file=item;
                if(item.has("primary")&&item.get("primary").getAsBoolean())break;
            }
        }
        return file;
    }
    private static final Set<String> sources=Set.of("cdn.modrinth.com","github.com","raw.githubusercontent.com","gitlab.com");
    static URI source(String text,boolean redirected)throws IOException{
        URI uri=URI.create(text);
        String host=uri.getHost();
        if(!"https".equals(uri.getScheme())||uri.getUserInfo()!=null||uri.getPort()!=-1||host==null||
            !(sources.contains(host)||redirected&&Set.of("release-assets.githubusercontent.com","objects.githubusercontent.com").contains(host)))
            throw new IOException("整合包包含不支持的下载来源 · "+host);
        return uri;
    }
    static InputStream open(String text)throws Exception{
        URI uri=source(text,false);
        for(int i=0;i<=4;i++){
            var req=HttpRequest.newBuilder(uri).timeout(Duration.ofMinutes(3)).header("User-Agent",USER_AGENT).build();
            var response=http.send(req,HttpResponse.BodyHandlers.ofInputStream());
            if(response.statusCode()==200)return response.body();
            response.body().close();
            if(!Set.of(301,302,303,307,308).contains(response.statusCode()))throw new IOException("HTTP "+response.statusCode()+" · "+uri.getHost());
            uri=source(uri.resolve(response.headers().firstValue("location").orElseThrow()).toString(),true);
        }
        throw new IOException("整合包下载重定向过多");
    }
    static String digest(JsonObject file)throws IOException{
        String hash=s(file.getAsJsonObject("hashes"),"sha512").toLowerCase(Locale.ROOT);
        if(!hash.matches("[0-9a-f]{128}"))throw new IOException("整合包文件缺少有效的 SHA-512");
        return hash;
    }
    static Plan inspect(Catalog.ReleaseFile selected)throws Exception{
        var file=archive(selected.data());
        if(file==null)throw new IOException("没有 .mrpack 文件");
        String hash=digest(file),url=s(file,"url");
        if(!"cdn.modrinth.com".equals(source(url,false).getHost()))throw new IOException("无效的整合包来源");
        var path=new FileTask("downloads/"+hash,url,hash).fetch(true);
        try{return parse(path,hash);}
        catch(RuntimeException e){throw new IOException("整合包清单格式无效",e);}
    }
    record Part(String name,String hash,List<String> urls){
        Path fetch()throws Exception{
            IOException failure=null;
            for(String url:urls)try{
                return new FileTask("downloads/"+hash,url,hash).fetch(true);
            }catch(IOException failed){failure=failed;}
            throw new IOException("无法下载 "+name+" · "+failure,failure);
        }
    }
    record Plan(Path archive,String hash,Info info,String version,String kind,String loader,List<Part> parts,List<String> overrides){
        String baseId(){return Loaders.key(version,kind);}
        long count(String dir){
            return java.util.stream.Stream.concat(parts.stream().map(Part::name),overrides.stream())
                .filter(n->n.startsWith(dir+"/")).map(n->n.split("/")[1]).distinct().count();
        }
    }
    static String safe(String name)throws IOException{
        String lower=name.toLowerCase(Locale.ROOT);
        if(name.isBlank()||name.contains("\\")||name.contains(":")||name.chars().anyMatch(Character::isISOControl)
            ||lower.startsWith("looks/")||lower.startsWith("mods/mclg-local-look.jar"))
            throw new IOException("整合包路径无效 · "+name);
        for(String component:name.split("/",-1))if(component.isBlank()||component.equals(".")||component.equals(".."))
            throw new IOException("整合包路径无效 · "+name);
        return name;
    }
    static Plan parse(Path path,String hash)throws IOException{
        try(var zip=new ZipFile(path.toFile())){
            var index=zip.getEntry("modrinth.index.json");
            if(index==null||index.getSize()<0||index.getSize()>8*1024*1024||zip.size()>50000)throw new IOException("整合包清单缺失或过大");
            JsonObject data;
            try(var in=zip.getInputStream(index)){
                data=JsonParser.parseString(new String(in.readNBytes((int)index.getSize()),UTF_8)).getAsJsonObject();
            }
            if(!"1".equals(s(data,"formatVersion"))||!"minecraft".equals(s(data,"game")))throw new IOException("不支持此整合包格式");
            var deps=data.getAsJsonObject("dependencies");
            String ver=s(deps,"minecraft"),kind="vanilla",loader="";
            if(!ver.matches("[0-9]+([.][0-9]+){1,2}"))throw new IOException("请使用 Minecraft 正式版整合包");
            for(String k:deps.keySet()){
                if(k.equals("minecraft"))continue;
                if(!loader.isEmpty())throw new IOException("整合包指定了多个加载器");
                kind=switch(k){
                    case "fabric-loader"->"fabric";
                    case "forge","neoforge"->k;
                    default->throw new IOException("暂不支持 "+k+"，请选择 Fabric、Forge、NeoForge 或原版整合包");
                };
                loader=s(deps,k);
                if(!loader.matches("[0-9][0-9a-zA-Z._+-]{0,63}")||loader.contains(".."))throw new IOException("无效的加载器版本");
            }
            var parts=new ArrayList<Part>();
            var seen=new HashSet<String>();
            for(var item:data.getAsJsonArray("files")){
                var file=item.getAsJsonObject();
                var env=file.getAsJsonObject("env");
                if(env!=null&&"unsupported".equals(Catalog.optional(env,"client")))continue;
                String name=safe(s(file,"path"));
                if(!seen.add(name.toLowerCase(Locale.ROOT)))throw new IOException("整合包文件重名 · "+name);
                var urls=new ArrayList<String>();
                for(var link:file.getAsJsonArray("downloads"))urls.add(source(link.getAsString(),false).toString());
                if(urls.isEmpty())throw new IOException("文件缺少下载地址 · "+name);
                parts.add(new Part(name,digest(file),urls));
            }
            var extra=new ArrayList<String>();
            long total=0;
            for(var e:Collections.list(zip.entries())){
                String name=e.getName();
                if(e.isDirectory()||!(name.startsWith("overrides/")||name.startsWith("client-overrides/")))continue;
                if(e.getSize()<0||e.getSize()>1024L*1024*1024||(total+=e.getSize())>4096L*1024*1024)throw new IOException("整合包解压内容过大");
                extra.add(safe(name.substring(name.indexOf('/')+1)));
            }
            return new Plan(path,hash,new Info(s(data,"name"),s(data,"versionId")),ver,kind,loader,List.copyOf(parts),List.copyOf(extra));
        }
    }
    static Versions.Release release(String version)throws Exception{
        if(version.equals("26.1"))return new Versions.Release(version,"","","");
        if(Files.isRegularFile(Versions.listFile))try{
            for(var r:Versions.saved())if(version.equals(r.id()))return r;
        }catch(Exception ignored){}
        return Versions.releases().stream().filter(r->version.equals(r.id())).findFirst()
            .orElseThrow(()->new IOException("不支持的 Minecraft 版本 · "+version));
    }
    static Versions.Profile install(Plan pack,String javaBin,Consumer<String> status)throws Exception{
        return install(pack,status,id->Loaders.installNew(release(pack.version()),pack.kind(),javaBin,status,id,pack.loader()));
    }
    interface Installer{Versions.Profile prepare(String id)throws Exception;}
    static Versions.Profile install(Plan pack,Consumer<String> status,Installer installer)throws Exception{
        if(!valid(pack.archive(),pack.hash()))throw new IOException("整合包已变化，请重新选择");
        String id=pack.baseId()+"+"+UUID.randomUUID().toString().substring(0,8);
        Files.createDirectories(base);
        Path dir=Files.createDirectory(Versions.directory(id));
        var pool=Executors.newFixedThreadPool(10);
        boolean complete=false;
        try{
            var files=new LinkedHashMap<String,Future<Path>>();
            for(var part:pack.parts())files.computeIfAbsent(part.hash(),h->pool.submit(part::fetch));
            // Workers write only to the content cache. Only this thread owns the new instance.
            names.put(id,pack.info());
            var profile=installer.prepare(id);
            var target=Files.createDirectories(dir.resolve("game"));
            int n=0;
            for(var part:pack.parts()){
                var transfer=files.get(part.hash());
                if(!transfer.isDone())status.accept("下载整合包资源   "+(n+1)+" / "+pack.parts().size()+"    ·    "+part.name());
                var src=transfer.get();
                Path dest=target.resolve(safe(part.name()));
                Files.createDirectories(dest.getParent());
                Files.copy(src,dest);
                if(++n%5==0||n==pack.parts().size())status.accept("安装整合包资源   "+n+" / "+pack.parts().size());
            }
            try(var zip=new ZipFile(pack.archive().toFile())){
                for(String prefix:List.of("overrides/","client-overrides/")){
                    for(var entry:Collections.list(zip.entries())){
                        if(entry.isDirectory()||!entry.getName().startsWith(prefix))continue;
                        Path dest=target.resolve(safe(entry.getName().substring(prefix.length())));
                        Files.createDirectories(dest.getParent());
                        try(var in=zip.getInputStream(entry);var out=Files.newOutputStream(dest)){
                            byte[] buf=new byte[32768];
                            long left=entry.getSize();
                            for(int len;(len=in.read(buf))!=-1;){
                                if((left-=len)<0)throw new IOException("解压文件大小不符");
                                out.write(buf,0,len);
                            }
                            if(left!=0)throw new IOException("整合包文件不完整");
                        }
                    }
                }
            }
            Versions.write(dir.resolve("pack.json"),pack.info());
            // installed.json is the commit marker. Incomplete instances never appear in the selector.
            Versions.write(dir.resolve("installed.json"),profile);
            complete=true;
            return profile;
        }finally{
            pool.shutdownNow();
            if(!complete){names.remove(id);Loaders.cleanup(dir);}
        }
    }
}
