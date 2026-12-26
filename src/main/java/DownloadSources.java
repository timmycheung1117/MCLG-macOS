import java.net.URI;
import java.time.ZoneId;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

final class DownloadSources {
    static final String HOST="bmclapi2.bangbang93.com";
    static final String[] OPTIONS={"按地区自动选择","优先官方源","优先 BMCLAPI"};
    static volatile int preference;
    private record Backup(boolean mirror,long until){}
    private static final ConcurrentHashMap<String,Backup> cooldown=new ConcurrentHashMap<>();
    static boolean mainland(String region,String zone){
        return "CN".equalsIgnoreCase(region)||"Asia/Shanghai".equals(zone)||"Asia/Urumqi".equals(zone);
    }
    static boolean preferMirror(){
        return preference==2||preference==0&&mainland(Locale.getDefault(Locale.Category.FORMAT).getCountry(),ZoneId.systemDefault().getId());
    }
    static String mirror(String url){
        URI u=URI.create(url);
        if(!"https".equals(u.getScheme())||u.getHost()==null||u.getUserInfo()!=null||u.getPort()!=-1||
           u.getRawQuery()!=null||u.getFragment()!=null||!u.normalize().equals(u))return null;
        String prefix=switch(u.getHost()){
            case "resources.download.minecraft.net" -> "/assets";
            case "libraries.minecraft.net","maven.fabricmc.net","maven.minecraftforge.net" -> "/maven";
            case "launcher.mojang.com","launchermeta.mojang.com","piston-data.mojang.com","piston-meta.mojang.com" -> "";
            default -> null;
        };
        return prefix==null?null:"https://"+HOST+prefix+u.getRawPath();
    }
    static boolean firstMirror(String original){
        var backup=cooldown.get(URI.create(original).getHost());
        return backup!=null&&System.nanoTime()-backup.until()<0?backup.mirror():preferMirror();
    }
    static void select(int choice){
        preference=choice;
        cooldown.clear();
    }
    static void preferBackup(String original,boolean mirror){
        cooldown.put(URI.create(original).getHost(),new Backup(mirror,System.nanoTime()+TimeUnit.MINUTES.toNanos(3)));
    }
}
