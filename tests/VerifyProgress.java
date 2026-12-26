import java.util.stream.LongStream;

class VerifyProgress {
    static void require(boolean yes){if(!yes)throw new AssertionError();}
    public static void main(String[] args)throws Exception{
        require(DownloadSources.mainland("CN","UTC"));
        require(DownloadSources.mainland("","Asia/Shanghai"));
        require(!DownloadSources.mainland("US","America/New_York"));
        String official="https://resources.download.minecraft.net/ab/abcd";
        require(DownloadSources.mirror(official).equals("https://bmclapi2.bangbang93.com/assets/ab/abcd"));
        require(DownloadSources.mirror("https://libraries.minecraft.net/org/example.jar").endsWith("/maven/org/example.jar"));
        for(String url:new String[]{"https://cdn.modrinth.com/v.jar","https://login.live.com/","http://libraries.minecraft.net/a",
                "https://libraries.minecraft.net.example/a","https://libraries.minecraft.net/a?param=b"})
            require(DownloadSources.mirror(url)==null);
        var game=java.util.List.of(official,DownloadSources.mirror(official));
        DownloadSources.select(2);
        var route=new DownloadSources.Route(game);
        require(route.current()==1&&route.switchFrom(1,false));
        require(new DownloadSources.Route(game).current()==0);
        DownloadSources.select(1);
        route=new DownloadSources.Route(game);
        require(route.current()==0&&route.switchFrom(0,false));
        require(new DownloadSources.Route(game).current()==1);
        DownloadSources.select(0);
        var combined=new DownloadSources.Route(java.util.List.of("https://a.invalid/test","https://b.invalid/test"));
        combined.opened();combined.opened();
        for(int i=0;i<2;i++)combined.received(200000);
        require(!combined.slow(0,System.nanoTime()+3_100_000_000L));
        combined.redirected(1,java.net.URI.create(combined.url(0)));
        require(!combined.switchFrom(0,false));
        combined.closed();combined.closed();
        for(String suffix:new String[]{".jar",".zip",".mrpack"}){
            String url="https://cdn.modrinth.com/data/abc/versions/def/item"+suffix;
            require(DownloadSources.resourceMirror(url).equals(url.replace("cdn.modrinth.com","mod.mcimirror.top")));
            require(DownloadSources.resourceMirror(url+"?secret=abc")==null);
            require(DownloadSources.route(new Engine.FileTask("test",url,"a".repeat(128),1234),true,java.util.List.of(url,"https://github.com/abc")).count()==3);
        }
        DownloadProgress.reset(true);
        DownloadProgress.plan("a",2048);
        DownloadProgress.plan("a",2048);
        DownloadProgress.plan("b",4096);
        var progress=DownloadProgress.begin("a",2048);
        progress.current.addAndGet(1024);
        require(DownloadProgress.snapshot().label(1024).contains("剩余约 5 秒"));
        DownloadProgress.begin("a",2048).current.addAndGet(2048);
        DownloadProgress.finish("a");
        require(DownloadProgress.snapshot().done()==2048&&DownloadProgress.snapshot().total()==6144);
        DownloadProgress.finish("b");
        require(!DownloadProgress.snapshot().active()&&DownloadProgress.snapshot().total()==2048);
        DownloadProgress.plan("c",-1);
        require(DownloadProgress.snapshot().label(1000).contains("剩余时间未知"));
        require(DownloadProgress.sum(LongStream.of(1024,2048)).equals("3.0 KB"));
        require(DownloadProgress.sum(LongStream.of(-1,2048)).equals("大小未知"));
        DownloadProgress.reset(false);
        for(String file:new String[]{"alipay.jpg","wechat.jpg"})require(Engine.resource(file).length>100000);
        System.out.println("PASS regional routing, cooldown, size, progress, retry accounting, ETA and support assets");
    }
}
