import java.awt.image.BufferedImage;
import java.nio.file.*;
import java.util.*;
import javax.imageio.ImageIO;

// Verify per-instance PNG imports and removal without opening a user's game.
class VerifyLooks {
    public static void main(String[] args)throws Exception{
        Path test=Files.createTempDirectory("mclg-looks");
        System.setProperty("mclg.dir",test.toString());
        try{
            var v=Engine.metadata("game");
            var ids=new ArrayList<String>();
            for(String kind:Loaders.TYPES){
                var id=Loaders.key("26.1",kind);ids.add(id);
                if(kind.equals("fabric"))Files.createFile(Files.createDirectories(Engine.cache).resolve("client.jar"));
                else Versions.write(Versions.directory(id).resolve("installed.json"),new Versions.Profile(id,"test",v,Loaders.empty(v)));
                Versions.select(id);
                for(boolean cape:new boolean[]{false,true}){
                    var img=new BufferedImage(64,cape?32:64,BufferedImage.TYPE_INT_ARGB);
                    img.setRGB(8,8,0xff000000|ids.size());
                    Path src=test.resolve(kind+".png");
                    ImageIO.write(img,"png",src.toFile());Catalog.png(src,cape);
                    if(!cape)Glass.remember(src);
                }
                if(ids.size()%2==0)Files.createFile(Engine.game.resolve("looks/slim"));
            }
            for(int n=0;n<ids.size();n++){
                Versions.select(ids.get(n));
                var path=Engine.game.resolve("looks");
                if(!Glass.inspect(Engine.game,false).title().equals(Loaders.TYPES[n]))throw new AssertionError("name");
                if(Files.exists(path.resolve("slim"))!=(n%2==1))throw new AssertionError("model");
                for(String part:List.of("skin","cape"))
                    if(ImageIO.read(path.resolve(part+".png").toFile()).getRGB(8,8)!=(0xff000000|(n+1)))throw new AssertionError(part);
                Files.delete(path.resolve(n%2==0?"skin.png":"cape.png"));
            }
            for(int n=0;n<ids.size();n++){
                Versions.select(ids.get(n));
                if(Files.exists(Engine.game.resolve("looks/skin.png"))!=(n%2==1)||
                   Files.exists(Engine.game.resolve("looks/cape.png"))!=(n%2==0))throw new AssertionError("removal");
                System.out.println("PASS "+Engine.mc);
            }
        }finally{
            try(var paths=Files.walk(test)){
                for(Path p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);
            }
        }
    }
}
