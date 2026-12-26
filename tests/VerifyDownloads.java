import com.google.gson.*;
import java.io.*;
import java.net.URLDecoder;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.*;
import static java.nio.charset.StandardCharsets.UTF_8;

// Simulated Modrinth metadata and locally generated, non-executable ZIP/JAR fixtures.
class VerifyDownloads {
    static class Fixtures extends Catalog implements Catalog.Source {
        final Map<String,JsonObject> versions=new HashMap<>(),projects=new HashMap<>();
        final Map<String,JsonArray> history=new HashMap<>();
        private static byte[] payload(String key,int kind)throws IOException{
            var out=new ByteArrayOutputStream();
            try(var zip=new ZipOutputStream(out)){
                zip.putNextEntry(new ZipEntry(new String[]{"fabric.mod.json","shaders/world0/test","pack.mcmeta"}[kind]));
                zip.write(("{\"id\":\""+key+"\",\"version\":\"1\"}").getBytes(UTF_8));
            }
            return out.toByteArray();
        }
        static JsonObject dep(String p,String v,String type){
            var o=new JsonObject();o.addProperty("project_id",p);o.addProperty("version_id",v);
            o.addProperty("dependency_type",type);return o;
        }
        static JsonObject need(String p){return dep(p,null,"required");}
        JsonObject add(String key,int k,JsonObject... deps)throws Exception{
            String id=key+"1";
            var meta=new JsonObject();meta.addProperty("id",key);meta.addProperty("title",key);
            meta.addProperty("project_type",types[k]);projects.put(key,meta);
            var row=new JsonObject();row.addProperty("id",id);row.addProperty("project_id",key);
            row.addProperty("name",key);row.addProperty("version_number","1.0");row.addProperty("version_type","release");
            row.addProperty("date_published","2026-01-01T00:00:00Z");
            var gs=new JsonArray();gs.add("26.1");row.add("game_versions",gs);
            var ls=new JsonArray();ls.add(loader(k));row.add("loaders",ls);
            var dl=new JsonArray();for(var d:deps)dl.add(d);row.add("dependencies",dl);
            var data=payload(key,k);
            String sha=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-512").digest(data));
            Files.write(Files.createDirectories(cache.resolve("downloads")).resolve(sha),data);
            var file=new JsonObject();file.addProperty("filename",key+(k==0?".jar":".zip"));
            file.addProperty("url","https://cdn.modrinth.com/fixture/"+key);
            file.addProperty("primary",true);var h=new JsonObject();h.addProperty("sha512",sha);file.add("hashes",h);
            var files=new JsonArray();files.add(file);row.add("files",files);
            versions.put(id,row);var list=new JsonArray();list.add(row);history.put(key,list);
            return row;
        }
        public JsonElement load(String path)throws IOException{
            if(path.contains("/version?"))return history.get(path.split("/")[1]);
            var map=path.startsWith("project")?projects:versions;
            if(!path.contains("?ids="))return Objects.requireNonNull(map.get(path.split("/")[1]),path);
            var result=new JsonArray();
            for(var id:JsonParser.parseString(URLDecoder.decode(path.split("=",2)[1],UTF_8)).getAsJsonArray())
                result.add(map.get(id.getAsString()));
            return result;
        }
        void test()throws Exception{
            Versions.select("26.1");
            var common=add("common",0,need("a"));
            add("a",0,need("common"),dep("ignored",null,"optional"));
            add("b",0,dep(null,"common1","required"));
            var top=add("top",0,need("a"),dep("b","b1","required"),need("b"),dep("embedded",null,"embedded"),dep("no",null,"incompatible"));
            var p=proposal(top,0,this);
            assertTrue(p.required().size()==4&&p.suggested().isEmpty(),"cycles, pins, dedup");
            assertTrue(!Files.exists(game.resolve("mods/top.jar")),"no install before confirmation");
            var shader=add("shader",1,need("top"));
            var pack=add("pack",2,need("shader"),need("top"));
            add(IRIS,0,need("common"));
            var sp=proposal(shader,1,this);
            assertTrue(sp.required().size()==5&&sp.suggested().size()==1&&sp.pick(false).size()==5,"optional shader provider");
            var pp=proposal(pack,2,this);
            assertTrue(pp.required().size()==6&&pp.suggested().isEmpty(),"transitive mixed kinds");
            assertTrue(batch(pp.required())==6,"install group");
            for(var d:pp.required()){
                assertTrue(valid(d.target(),d.hash()),"installed hash");Files.delete(cache.resolve("downloads").resolve(d.hash()));
            }
            assertTrue(batch(pp.required())==0,"reuse without cache or network");
            var old=game.resolve("mods/top.jar");
            var saved=Files.readAllBytes(old);
            Files.writeString(old,"another file");
            Files.write(cache.resolve("downloads").resolve(p.required().get(0).hash()),saved);
            add("late",2,need("top"));
            var conflict=add("middle",2,need("top"),need("late"));
            Files.writeString(game.resolve("resourcepacks/late.zip"),"different file");
            Files.write(old,saved);
            try(var zip=new ZipOutputStream(Files.newOutputStream(old))){
                zip.putNextEntry(new ZipEntry("fabric.mod.json"));
                zip.write("{\"id\":\"top\",\"version\":\"old\"}".getBytes(UTF_8));
            }
            var backup=Files.readAllBytes(old);
            var failure=proposal(conflict,2,this);
            expect(()->batch(failure.required()),"同名");
            assertTrue(!Files.exists(game.resolve("resourcepacks/middle.zip"))&&Arrays.equals(backup,Files.readAllBytes(old)),"rollback");
            var packPath=game.resolve("resourcepacks/pack.zip");
            Files.move(packPath,Files.createDirectories(Management.location(game,2,false)).resolve("pack.zip"));
            assertTrue(batch(List.of(pp.required().get(0)))==1&&Files.exists(packPath),"restore disabled pack");
            var clash=add("clash",0,dep("b","b1","required"),dep("b","b2","required"));
            expect(()->proposal(clash,0,this),"冲突");
            var wrong=add("wrong",0,dep("a","b1","required"));
            expect(()->proposal(wrong,0,this),"不匹配");
            var external=add("external",0,dep(null,null,"required"));
            expect(()->proposal(external,0,this),"缺少");
            var traversal=add("unsafe",0);
            traversal.getAsJsonArray("files").get(0).getAsJsonObject().addProperty("filename","../unsafe.jar");
            expect(()->proposal(traversal,0,this),"文件名");
            var bad=add("bad",0,dep("common","common1","required"));
            common.getAsJsonArray("loaders").set(0,new JsonPrimitive("forge"));
            expect(()->proposal(bad,0,this),"不兼容");
            var alternative=bad.deepCopy();
            alternative.addProperty("date_published","2025-12-01T00:00:00Z");
            alternative.addProperty("version_number","0.9");alternative.addProperty("id","bad0");
            alternative.add("dependencies",new JsonArray());history.get("bad").add(alternative);
            var offer=proposal(bad,0,this);
            assertTrue(offer.note().contains("0.9")&&offer.required().size()==1&&offer.required().get(0).version().equals("bad0"),"explicit alternative");
            System.out.println("PASS dependency graph, compatibility, optional loader, cache reuse, rollback, file checks");
        }
    }
    interface Action {void run()throws Exception;}
    static void expect(Action task,String expected)throws Exception{
        try{task.run();throw new AssertionError(expected);}
        catch(IOException e){if(!e.getMessage().contains(expected))throw e;}
    }
    static void assertTrue(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    public static void main(String[] args)throws Exception{
        var dir=Files.createTempDirectory("mclg-downloads");
        System.setProperty("mclg.dir",dir.toString());
        try{new Fixtures().test();}finally{
            try(var paths=Files.walk(dir)){for(var path:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}
        }
    }
}
