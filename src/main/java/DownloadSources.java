import java.net.URI;
import java.time.ZoneId;
import java.util.*;
import java.util.concurrent.*;

final class DownloadSources {
    static final String HOST="bmclapi2.bangbang93.com", MCIM="mod.mcimirror.top";
    static final String[] OPTIONS={"自动测速","优先官方源","优先 BMCLAPI"};
    static volatile int preference;
    private static final Map<String,Ranking> rankings=new ConcurrentHashMap<>();
    private static final class Ranking {
        volatile int winner=-1;
        volatile long until;
        boolean sampling;
        void prefer(int i){winner=i;until=System.nanoTime()+TimeUnit.MINUTES.toNanos(2);}
        int winner(){return until-System.nanoTime()>0?winner:-1;}
    }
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
        if("maven.neoforged.net".equals(u.getHost())&&u.getRawPath().startsWith("/releases/"))
            return "https://"+HOST+"/maven/"+u.getRawPath().substring("/releases/".length());
        return prefix==null?null:"https://"+HOST+prefix+u.getRawPath();
    }
    static String resourceMirror(String url){
        URI u=URI.create(url);
        if(!"https".equals(u.getScheme())||!"cdn.modrinth.com".equals(u.getHost())||u.getUserInfo()!=null||
            u.getPort()!=-1||u.getRawQuery()!=null||u.getFragment()!=null||!u.normalize().equals(u)||
            !u.getRawPath().matches("/data/[a-zA-Z0-9_-]+/versions/[a-zA-Z0-9_-]+/[^/]+"))return null;
        return "https://"+MCIM+u.getRawPath();
    }
    static void select(int choice){preference=choice;rankings.clear();}

    // A route belongs to a single file. Only a host ordering is shared with
    // subsequent downloads, never URLs or file-specific redirects.
    static final class Route {
        private final List<String> urls;
        private final Ranking ranking;
        private final boolean automatic;
        private volatile int preferred;
        private long switched;
        private int changes;
        private final Set<Integer> duplicates=ConcurrentHashMap.newKeySet();
        private final java.util.concurrent.atomic.LongAdder received=new java.util.concurrent.atomic.LongAdder();
        private int streams;
        private long window,baseline;
        private double peak;
        Route(List<String> urls){
            this.urls=List.copyOf(urls);
            String key=urls.stream().map(s->URI.create(s).getAuthority()).reduce((a,b)->a+"|"+b).orElseThrow();
            ranking=rankings.computeIfAbsent(key,k->new Ranking());
            boolean minecraft=urls.size()>1&&HOST.equals(URI.create(urls.get(1)).getHost());
            automatic=!minecraft||preference==0;
            int best=ranking.winner();
            preferred=best>=0?best:minecraft&&preferMirror()?1:0;
        }
        int count(){return urls.size();}
        String url(int i){return urls.get(i);}
        boolean sampling()throws InterruptedException{
            if(!automatic||count()<2)return false;
            synchronized(ranking){
                while(ranking.sampling)ranking.wait();
                int cached=ranking.winner();
                if(cached>=0){preferred=cached;return false;}
                ranking.sampling=true;
                return true;
            }
        }
        void sampled(int best){
            synchronized(ranking){
                if(best>=0){preferred=best;ranking.prefer(best);}
                else{
                    ranking.winner=preferred;
                    ranking.until=System.nanoTime()+TimeUnit.SECONDS.toNanos(15);
                }
                ranking.sampling=false;
                ranking.notifyAll();
            }
        }
        void redirected(int index,URI target){
            if(index>0&&target.equals(URI.create(url(0))))duplicates.add(index);
        }
        synchronized void opened(){
            if(streams++==0){window=System.nanoTime();baseline=received.sum();peak=0;}
        }
        synchronized void closed(){streams--;}
        void received(int n){received.add(n);}
        // Count all parallel ranges of this file together. One slow TCP
        // connection should not cause every healthy range to be discarded.
        synchronized boolean slow(int index,long now){
            if(current()!=index||now-window<TimeUnit.SECONDS.toNanos(3))return false;
            long total=received.sum();
            double speed=(total-baseline)*1e9/(now-window);
            boolean below=speed<96*1024||speed<peak*.20;
            peak=Math.max(peak*.7,speed);
            baseline=total;window=now;
            return below&&switchFrom(index,true);
        }
        int current(){return preferred;}
        synchronized boolean switchFrom(int from,boolean slow){
            if(count()==1)return false;
            if(current()!=from)return true;
            long now=System.nanoTime();
            long cooldown=TimeUnit.SECONDS.toNanos(changes>=count()-1?45:12);
            if(slow&&changes>0&&now-switched<cooldown)return false;
            int next=(from+1)%count();
            while(next!=from&&duplicates.contains(next))next=(next+1)%count();
            if(next==from)return false;
            preferred=next;changes++;switched=now;window=now;baseline=received.sum();peak=0;
            ranking.prefer(preferred);
            return true;
        }
    }
    static Route route(Engine.FileTask file,boolean pack,List<String> alternatives)throws java.io.IOException{
        String url=file.url();
        var urls=new LinkedHashSet<String>();
        urls.add(url);
        if(pack){
            Modpacks.source(url,false);
            for(String other:alternatives){Modpacks.source(other,false);urls.add(other);}
        }
        if(file.hash().length()==128){
            for(String candidate:List.copyOf(urls)){
                String alt=resourceMirror(candidate);
                if(alt!=null)urls.add(alt);
            }
        }else if(!pack){
            String alt=mirror(url);
            if(alt!=null)urls.add(alt);
        }
        return new Route(List.copyOf(urls));
    }
}
