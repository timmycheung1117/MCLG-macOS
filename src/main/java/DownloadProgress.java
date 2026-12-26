import java.util.*;
import java.util.concurrent.atomic.AtomicLong;

// One foreground operation may prepare a modpack and the game at the same time.
final class DownloadProgress {
    private static final Map<String,Part> pending=new HashMap<>();
    private static long completed;
    private static boolean enabled;
    static final class Part {
        volatile long size;
        final AtomicLong current=new AtomicLong();
        Part(long size){this.size=size;}
    }
    static synchronized void reset(boolean active){pending.clear();completed=0;enabled=active;}
    static synchronized void plan(String hash,long size){
        if(enabled)pending.computeIfAbsent(hash,key->new Part(size));
    }
    static synchronized Part begin(String hash,long size){
        if(!enabled)return null;
        Part part=new Part(size);
        pending.put(hash,part);
        return part;
    }
    static synchronized void finish(String hash){
        Part p=pending.remove(hash);
        if(p!=null)completed+=p.current.get();
    }
    record Snapshot(long done,long total,boolean active){
        String label(double speed){
            String bytes=format(done)+" / "+(total<0?"大小未知":format(total));
            if(!active)return "";
            if(speed<=0)return bytes+"   ·   等待数据";
            String eta=total<0?"剩余时间未知":done>=total?"正在校验":"剩余约 "+duration((long)Math.ceil((total-done)/speed));
            return bytes+"   ·   "+format((long)speed)+"/s   ·   "+eta;
        }
    }
    static synchronized Snapshot snapshot(){
        long done=completed,total=completed;
        boolean unknown=false;
        for(Part part:pending.values()){
            long size=part.size;
            if(size<0)unknown=true;
            total+=Math.max(0,size);
            done+=size<0?part.current.get():Math.min(size,part.current.get());
        }
        return new Snapshot(done,unknown?-1:total,!pending.isEmpty());
    }
    static String format(long bytes){
        if(bytes<0)return "大小未知";
        if(bytes<1024)return bytes+" B";
        int unit=bytes>=1L<<30?3:bytes>=1L<<20?2:1;
        return String.format(Locale.ROOT,"%.1f %s",bytes/(double)(1L<<(10*unit)),new String[]{"B","KB","MB","GB"}[unit]);
    }
    static String duration(long seconds){
        if(seconds<60)return Math.max(1,seconds)+" 秒";
        if(seconds<3600)return seconds/60+" 分 "+seconds%60+" 秒";
        return seconds/3600+" 小时 "+seconds/60%60+" 分";
    }
    static String sum(java.util.stream.LongStream sizes){
        long total=0;
        for(var it=sizes.iterator();it.hasNext();){
            long n=it.nextLong();
            if(n<0||Long.MAX_VALUE-total<n)return "大小未知";
            total+=n;
        }
        return format(total);
    }
}
