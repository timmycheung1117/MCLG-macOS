import com.google.gson.*;
import java.io.*;
import java.net.http.*;
import java.nio.file.*;
import java.util.*;
import javax.imageio.ImageIO;
import static java.nio.charset.StandardCharsets.UTF_8;

final class OnlineLook {
    record Cape(String id,String alias,boolean active){
        public String toString(){return alias+(active?"  ·  当前使用":"");}
    }
    record Skin(byte[] png,boolean slim){
        String variant(){return slim?"slim":"classic";}
        String fingerprint()throws Exception{
            return variant()+":"+HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(png));
        }
    }
    static Skin read(Path game)throws IOException{
        var file=game.resolve("looks/skin.png");
        if(!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)||Files.size(file)>4194304)throw new IOException("请先导入 64 × 64 PNG 皮肤");
        // Re-encode the selected pixels. Never send the source path or PNG metadata.
        try(var in=ImageIO.createImageInputStream(file.toFile())){
            var reader=ImageIO.getImageReadersByFormatName("PNG").next();
            try{
                reader.setInput(in);
                if(reader.getWidth(0)!=64||reader.getHeight(0)!=64)throw new IOException("皮肤必须为 64 × 64 PNG");
                var out=new ByteArrayOutputStream();
                ImageIO.write(reader.read(0),"png",out);
                return new Skin(out.toByteArray(),Files.exists(game.resolve("looks/slim")));
            }finally{reader.dispose();}
        }
    }
    static List<Cape> capes(JsonObject profile){
        var list=new ArrayList<Cape>();
        if(profile.has("capes")&&profile.get("capes").isJsonArray())for(var elem:profile.getAsJsonArray("capes")){
            var c=elem.getAsJsonObject();
            String id=Catalog.optional(c,"id"),name=Catalog.optional(c,"alias");
            if(id!=null&&!id.isBlank())list.add(new Cape(id,name==null||name.isBlank()?id:name,"ACTIVE".equals(Catalog.optional(c,"state"))));
        }
        return List.copyOf(list);
    }
    static HttpRequest.Builder request(Auth.Account a,String suffix){
        return Auth.request(Auth.MC+"minecraft/profile/"+suffix).header("Authorization","Bearer "+a.token);
    }
    static HttpRequest upload(Auth.Account a,Skin skin){
        String boundary="MCLG"+UUID.randomUUID();
        String head="--"+boundary+"\r\nContent-Disposition: form-data; name=\"variant\"\r\n\r\n"+skin.variant()
            +"\r\n--"+boundary+"\r\nContent-Disposition: form-data; name=\"file\"; filename=\"skin.png\"\r\nContent-Type: image/png\r\n\r\n";
        var data=List.of(head.getBytes(UTF_8),skin.png(),("\r\n--"+boundary+"--\r\n").getBytes(UTF_8));
        return request(a,"skins").header("Content-Type","multipart/form-data; boundary="+boundary)
            .POST(HttpRequest.BodyPublishers.ofByteArrays(data)).build();
    }
    static HttpRequest cape(Auth.Account a,Cape selection)throws IOException{
        var req=request(a,"capes/active");
        if(selection==null)return req.DELETE().build();
        if(!a.capes.contains(selection))throw new IOException("该账号没有此披风");
        return req.header("Content-Type","application/json").PUT(HttpRequest.BodyPublishers.ofString(
            Auth.gson.toJson(Map.of("capeId",selection.id())))).build();
    }
    static JsonObject send(HttpRequest req)throws Exception{
        var res=Engine.http.send(req,HttpResponse.BodyHandlers.ofString());
        int code=res.statusCode();
        if(code/100!=2)throw new IOException("正版外观同步失败（HTTP "+code+"）。"+switch(code){
            case 400->"请检查皮肤格式或披风选择。";
            case 401,403->"请重新登录并检查账号与应用权限。";
            case 429->"修改过于频繁，请稍后重试。";
            default->"请稍后重试。";
        });
        return res.body().isBlank()?new JsonObject():JsonParser.parseString(res.body()).getAsJsonObject();
    }
    static String key(Auth.Account a,String instance){return "syncSkin."+instance+"."+a.id;}
    static boolean current(Auth.Account a,Skin skin,String saved)throws Exception{
        return a.skinUrl!=null&&a.slim==skin.slim()&&saved.equals(skin.fingerprint()+" "+a.skinUrl);
    }
    static String publish(Auth.Account a,Skin skin)throws Exception{
        var result=send(upload(a,skin));
        if(!a.id.toString().replace("-","").equalsIgnoreCase(Catalog.optional(result,"id")))throw new IOException("未能确认账号外观，请稍后重新登录检查");
        Auth.readProfile(a,result);
        if(a.skinUrl==null||a.skinUrl.isBlank()||a.slim!=skin.slim())throw new IOException("尚未确认新皮肤，请稍后检查正版账号");
        return skin.fingerprint()+" "+a.skinUrl;
    }
}
