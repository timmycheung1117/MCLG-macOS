import java.nio.file.*;
import java.util.*;
import java.net.URI;
import java.io.IOException;
import java.net.HttpURLConnection;
class VerifySite {
 // A streamed body can stall after the response headers have arrived. Give
 // each large download its own connection and a timeout on individual reads.
 static byte[] readSegment(URI uri,int limit)throws Exception{
   for(int attempt=1;;attempt++){
     var connection=(HttpURLConnection)uri.toURL().openConnection();
     connection.setConnectTimeout(15000);
     connection.setReadTimeout(45000);
     connection.setInstanceFollowRedirects(false);
     connection.setUseCaches(false);
     connection.setRequestProperty("User-Agent",Engine.USER_AGENT);
     connection.setRequestProperty("Connection","close");
     try{
       int status=connection.getResponseCode();
       if(status!=200)throw new IOException("HTTP "+status+" "+uri);
       try(var in=connection.getInputStream()){
         byte[] bytes=in.readNBytes(limit+1);
         long size=connection.getContentLengthLong();
         if(bytes.length>limit||size>=0&&size!=bytes.length)throw new IOException("Invalid length "+uri);
         return bytes;
       }
     }catch(IOException failure){
       if(attempt>=3)throw failure;
       System.err.println("Retry "+uri.getPath()+" after "+failure);
     }finally{connection.disconnect();}
     Thread.sleep(1000L*attempt);
   }
 }
 public static void main(String[] args)throws Exception{
   boolean remote=args.length==1&&args[0].equals("--live");
   var source=remote?Updates.OFFICIAL:Path.of("../MCLG-Website/dist").toUri();
   var offer=Updates.check(source);
   if(!offer.version().equals(Updates.VERSION)||!Updates.notes(offer).equals(Updates.localNotes()))throw new Exception("Version or signed notes mismatch");
   Path state=Path.of("../.private/pending-site");
   if(!Files.exists(state))state=Path.of("../.private/published-site");
   if(!Files.readString(state).equals(offer.version()+"\n"+offer.digest()+"\n"))throw new Exception("Unexpected release");
   byte[] bytes=Files.readAllBytes(Path.of("../releases/macOS",offer.version(),"MCLG.jar"));
   if(!HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes)).equals(offer.digest()))throw new Exception("Signature mismatch");
   var files=new ArrayList<>(List.of("MCLG.jar","latest.txt","notes.txt","index.html","home.png","skin.png","detail.png","MCLG.png","ios-0.1-0.bin","ios-0.1-1.bin","ios-0.1-2.bin","ios-0.1-3.bin","MCLG-Fabric-1.16.5.zip"));
   var config=com.google.gson.JsonParser.parseString(Files.readString(Path.of("../MCLG-Website/data/releases.json"))).getAsJsonObject();
   files.add("MCLG.dmg");
   Path mac=Path.of("../releases/macOS",offer.version());
   var dmg=Path.of("../MCLG-Website/dist/MCLG.dmg");
   var digest=HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(dmg)));
   var manifest=com.google.gson.JsonParser.parseString(Files.readString(mac.resolve("manifest.json"))).getAsJsonObject();
   var html=Files.readString(dmg.resolveSibling("index.html"));
   if(Files.mismatch(dmg,mac.resolve("MCLG.dmg"))!=-1||!digest.equals(config.get("dmg_sha256").getAsString())
      ||!digest.equals(manifest.getAsJsonObject("files").get("MCLG.dmg").getAsString())||!html.contains(digest)
      ||!html.contains("href=\"MCLG.dmg\"")||html.contains("href=\"MCLG.jar\""))
       throw new IOException("Mac disk image mismatch");
   long length=Files.size(Path.of("../releases/iOS",config.get("horizon").getAsString(),"MCLG-Horizon.ipa"));
   for(int i=0; i*18L*1024*1024<length; i++)files.add("horizon-0.2-"+i+".bin");
   var pool=java.util.concurrent.Executors.newFixedThreadPool(remote?3:1);
   try {
    var checks=new ArrayList<java.util.concurrent.Future<String>>();
    for(String file:files)checks.add(pool.submit(()->{
    int limit=64*1024*1024;
    var content=remote&&file.endsWith(".bin")?readSegment(source.resolve(file),limit)
        :Updates.read(source,remote&&file.equals("index.html")?"":file,limit);
    byte[] expected=Files.readAllBytes(Path.of("../MCLG-Website/dist",file));
    if(!Arrays.equals(content,expected)){
      if(!remote||!file.equals("index.html")||content.length<=expected.length||
           Arrays.mismatch(content,expected)!=expected.length)throw new Exception("Mismatch "+file);
      String suffix=new String(content,expected.length,content.length-expected.length,java.nio.charset.StandardCharsets.UTF_8).strip();
      if(!suffix.startsWith("<script>")||!suffix.contains("window.__CF$cv$params")||!suffix.endsWith("</script>"))throw new Exception("Unexpected hosting markup");
      System.out.println("Cloudflare appended its script after the complete HTML page");
    }
     return file;
    }));
    for(var check:checks)System.out.println("OK "+check.get());
   } finally {pool.shutdownNow();}
 }
}
