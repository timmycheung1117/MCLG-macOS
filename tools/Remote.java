class Remote {
 public static void main(String[] args)throws Exception{
  var publicRelease=Updates.check(Updates.OFFICIAL);
  var local=Updates.check(java.nio.file.Path.of("../MCLG-Website/dist").toUri());
  if(Updates.newer(publicRelease.version()))throw new Exception("Remote release is newer");
  if(publicRelease.version().equals(local.version())&&!publicRelease.digest().equals(local.digest()))throw new Exception("Version conflict");
  System.out.println("Official release "+publicRelease.version());
 }
}
