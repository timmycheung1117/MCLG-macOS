import javax.swing.*;
import javax.swing.border.*;
import java.awt.*;
import java.awt.event.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.*;
import java.util.function.Consumer;

public class MCLG extends Style {
    final JList<Mod> modList=new JList<>();
    final JLabel counts=hint("正在读取…");
    final JTextField filter=new JTextField(15);
    List<Mod> installed=List.of();
    int generation;
    final JButton go=primary("启动游戏",this::launch);
    final JTextField client=new JTextField(29);
    JFrame frame=new JFrame("MCLG 启动器");
    JPanel deck=new JPanel(new CardLayout());
    JLabel status=label("准备就绪",13,muted),look=label("",14,green);
    JProgressBar progress=new JProgressBar();
    final JLabel rate=hint("");
    double averageRate;
    long lastBytes,lastTick;
    final JButton pauseDownload=button("暂停下载",this::toggleDownload);
    void toggleDownload(){
        boolean suspended=!Transfers.paused();
        Transfers.pause(suspended);
        averageRate=0;lastTick=System.nanoTime();lastBytes=Transfers.bytes();
        pauseDownload.setText(suspended?"继续下载":"暂停下载");
        pauseDownload.setToolTipText(suspended?"从已保存的位置继续":"暂停本次任务中的所有下载");
        if(suspended)rate.setText("已暂停 · 进度已保存");
    }
    final javax.swing.Timer meter=new javax.swing.Timer(400,e->{
        long now=System.nanoTime(),bytes=Transfers.bytes();
        double perSecond=(bytes-lastBytes)*1e9/Math.max(1,now-lastTick);
        averageRate=averageRate==0?perSecond:averageRate*.65+perSecond*.35;
        if(averageRate<1)averageRate=0;
        var current=DownloadProgress.snapshot();
        boolean paused=Transfers.paused();
        pauseDownload.setVisible(current.active()||paused);
        String sizes=DownloadProgress.format(current.done())+" / "+DownloadProgress.format(current.total());
        rate.setText(paused?"已暂停   ·   "+sizes:current.label(averageRate));
        rate.setToolTipText(Transfers.activity);
        if(current.active())status.setText(paused?"已保存下载进度":Transfers.activity);
        progress.setIndeterminate(!current.active()||current.total()<=0);
        if(!progress.isIndeterminate())progress.setValue((int)(100.0*current.done()/current.total()));
        lastBytes=bytes;lastTick=now;
    });
    JTextField name=new JTextField("Player",14),query=new JTextField(16);
    JComboBox<String> mode=new JComboBox<>(new String[]{"离线单人","微软正版登录"});
    JComboBox<Integer> memory=new JComboBox<>(new Integer[]{2,3,4,6,8,12});
    JComboBox<String> kind=new JComboBox<>(new String[]{"模组","光影包","资源包","整合包"});
    JCheckBox slim=new JCheckBox("细胳膊模型");
    JList<Hit> hits=new JList<>();
    JTextArea description=new JTextArea(3,32);
    Properties prefs=new Properties();
    Path config=home.resolve("launcher.properties");
    static String defaultJava(){
        if(Runtime.version().feature()!=25)try{
            var p=new ProcessBuilder("/usr/libexec/java_home","-F","-v","25").start();
            String home=new String(p.getInputStream().readAllBytes()).strip();
            if(p.waitFor()==0&&!home.isEmpty())return home+"/bin/java";
        }catch(Exception ignored){}
        return currentJava();
    }
    String runtime=defaultJava();
    JLabel javaPath=label("",13,muted);
    boolean busy;
    final DownloadQueue downloadsQueue=new DownloadQueue(home.resolve("downloads-v1.json"),()->runtime,
        job->SwingUtilities.invokeLater(()->onDownload(job)),this::message);
    final DownloadsPage managerPage=new DownloadsPage(this,downloadsQueue);
    final javax.swing.Timer taskTimer=new javax.swing.Timer(450,e->{
        if(this.currentPage==12)managerPage.refresh();
        var jobs=downloadsQueue.list();
        int active=0;double speed=0;
        for(var j:jobs)if(j.state==DownloadQueue.State.RUNNING||j.state==DownloadQueue.State.INSTALLING){active++;speed+=j.speed;}
        if(!busy)rate.setText(active==0?"":"下载管理   ·   "+active+" 个任务   ·   "+DownloadProgress.format((long)speed)+"/s");
    });
    String launchAfter;
    void enqueue(DownloadQueue.Request request){
        var job=downloadsQueue.add(request);
        if(job.state==DownloadQueue.State.PAUSED||job.state==DownloadQueue.State.FAILED)downloadsQueue.resume(job);
        show(12);message("已加入下载管理   ·   "+request.name());
    }
    void onDownload(DownloadQueue.Job job){
        if(!frame.isDisplayable())return;
        var r=job.request;
        managerPage.refresh();
        if(job.state==DownloadQueue.State.CONFIRM){
            if(currentPage==12&&!busy)confirmPlan(job);
            else message("整合包清单已下载，请在下载管理中确认安装");
            return;
        }
        if(job.state==DownloadQueue.State.FAILED){message("下载未完成，请在下载管理中查看原因");return;}
        if(job.state!=DownloadQueue.State.DONE)return;
        if(r.kind()==DownloadQueue.Kind.LAUNCHER){
            String reopen=Boolean.getBoolean("mclg.macBundle")?"请重新打开 MCLG.app。":"请再次双击原来的 JAR 文件。";
            JOptionPane.showMessageDialog(frame,"已安装 MCLG "+r.upgrade().version()+"。"+reopen);
            closeApp();return;
        }
        if(r.kind()==DownloadQueue.Kind.VERSION||r.kind()==DownloadQueue.Kind.PACK){
            refreshLocal();refreshModpacks();versions.repaint();
            if(!busy&&currentPage==12&&downloadsQueue.list().stream().noneMatch(j->!j.state.finished()&&j.state!=DownloadQueue.State.FAILED))
                switchTo(r.instance());
        }else if(r.instance().equals(mc)){
            if(currentPage==2)refresh();
            if(currentPage==7)shaders.reload();
            if(currentPage==8)resources.reload();
            if(r.kind()==DownloadQueue.Kind.REPAIR&&job.id.equals(launchAfter)&&!busy){
                launchAfter=null;launch();return;
            }
        }
        message("下载完成   ·   "+r.name());
    }
    void closeApp(){
        if(busy&&JOptionPane.showConfirmDialog(frame,"退出将结束当前操作。未完成的下载下次自动继续。","退出 MCLG",JOptionPane.OK_CANCEL_OPTION)!=0)return;
        try{save();}catch(Exception e){error(e);return;}
        downloadsQueue.close();taskTimer.stop();frame.setEnabled(false);message("正在保存下载进度…");
        new Thread(()->{try{downloadsQueue.awaitClose(10);}catch(InterruptedException ignored){}
            System.exit(0);},"MCLG shutdown").start();
    }
    ArrayList<JButton> tabs=new ArrayList<>();
    String[] headings={"启动游戏","下载中心","模组管理","导入文件","角色外观","运行设置","版本管理","光影管理","资源包管理","启动器个性化","整合包管理","支持作者","下载管理"};
    static JLabel label(String text,int size,Color color){
        var l=new JLabel(text);l.putClientProperty("html.disable",true);l.setFont(new Font("SansSerif",size>=16?1:0,size));l.setForeground(color);return l;
    }
    static JPanel panel(LayoutManager layout){
        var p=new JPanel(layout);p.setOpaque(false);return p;
    }
    static JPanel row(Component... items){
        var p=panel(new FlowLayout(FlowLayout.LEFT,8,4));for(var item:items)p.add(item);return p;
    }
    static JButton button(String text,Runnable action){
        var b=new JButton(text){
            protected void paintComponent(Graphics graphics){
                Graphics2D g=(Graphics2D)graphics.create();
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
                g.setColor(getModel().isPressed()?getBackground().darker():getModel().isRollover()?new Color(Math.max(0,getBackground().getRed()-10),Math.max(0,getBackground().getGreen()-9),Math.max(0,getBackground().getBlue()-6)):getBackground());
                g.fillRoundRect(0,0,getWidth(),getHeight(),14,14);g.dispose();super.paintComponent(graphics);
            }
        };
        b.setUI(new javax.swing.plaf.basic.BasicButtonUI());
        b.setContentAreaFilled(false);b.setOpaque(false);b.setRolloverEnabled(true);b.setFocusPainted(false);
        b.setFont(new Font("SansSerif",1,14));b.setBorder(new EmptyBorder(11,17,11,17));
        tint(b,1);b.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        b.addActionListener(e->action.run());return b;
    }
    static JButton primary(String text,Runnable action){
        var b=button(text,action);tint(b,0);return b;
    }
    static JPanel stack(Component... children){
        var p=panel(null);p.setLayout(new BoxLayout(p,BoxLayout.Y_AXIS));
        for(Component child:children){
            var wrapper=panel(new BorderLayout());wrapper.add(child);
            wrapper.setMaximumSize(new Dimension(2000,child.getPreferredSize().height));
            p.add(wrapper);p.add(Box.createVerticalStrut(12));
        }
        return p;
    }
    static JLabel hint(String t){return label(t,13,muted);}
    static JLabel title(String t){return label(t,24,ink);}
    void show(int i){
        currentPage=i;
        if(i==0)readSkin();
        rail.select(tabs.get(i));
        if(i==2)refresh();
        if(i==4)updateLook();
        if(i==6)refreshLocal();
        if(i==7)shaders.reload();
        if(i==8)resources.reload();
        if(i==10)refreshModpacks();
        if(i==12)managerPage.refresh();
        if(i==1&&(Versions.installed(mc)||kind.getSelectedIndex()==3)&&downloadsPane.getSelectedIndex()==0&&!busy&&hits.getModel().getSize()==0&&query.getText().isBlank())popular();
        ((CardLayout)deck.getLayout()).show(deck,""+i);
        for(int n=0;n<tabs.size();n++){
            tabs.get(n).setFont(new Font("SansSerif",n==i?Font.BOLD:Font.PLAIN,15));tabs.get(n).setForeground(n==i?colors[3]:muted);
        }
    }
    void message(String text){SwingUtilities.invokeLater(()->{status.setText(text);status.setToolTipText(text);});}
    void error(Throwable t){
        while(t instanceof ExecutionException||t instanceof CompletionException)t=t.getCause();
        String msg=t.getMessage()==null?t.toString():t.getMessage();
        message("操作未完成");
        var area=new JTextArea(msg,5,36);area.setLineWrap(true);area.setWrapStyleWord(true);area.setEditable(false);
        JOptionPane.showMessageDialog(frame,new JScrollPane(area),"MCLG 提示",JOptionPane.WARNING_MESSAGE);
    }
    <T> void work(String text,Callable<T> job,Consumer<T> done){
        if(busy){Toolkit.getDefaultToolkit().beep();return;}
        Transfers.pause(false);Transfers.activity="正在准备下载";pauseDownload.setText("暂停下载");
        DownloadProgress.reset(true);averageRate=0;
        lastBytes=Transfers.bytes();lastTick=System.nanoTime();meter.start();
        busy=true;choice.setEnabled(false);installVersion.setEnabled(false);go.setEnabled(false);message(text);progress.setVisible(true);progress.setIndeterminate(true);
        new SwingWorker<T,Void>(){
            protected T doInBackground()throws Exception{return job.call();}
            protected void done(){
                meter.stop();Transfers.pause(false);pauseDownload.setVisible(false);DownloadProgress.reset(false);rate.setText("");
                busy=false;choice.setEnabled(true);installVersion.setEnabled(versions.getSelectedIndex()>=0);go.setEnabled(true);progress.setIndeterminate(false);progress.setVisible(false);
                try{done.accept(get());}catch(Exception e){
                    Throwable cause=e;
                    while(cause.getCause()!=null)cause=cause.getCause();
                    if(cause instanceof Engine.RepairNeeded){
                        var task=downloadsQueue.add(DownloadQueue.Request.repair(mc));
                        downloadsQueue.resume(task);launchAfter=task.id;show(12);
                        message("正在补全游戏文件，完成后继续启动");
                    }else error(e);
                }
            }
        }.execute();
    }
    void open(Path path){
        try{Desktop.getDesktop().open(Files.createDirectories(path).toFile());}catch(Exception e){error(e);}
    }
    Path choose(String caption){
        var dialog=new FileDialog(frame,caption,FileDialog.LOAD);dialog.setVisible(true);
        return dialog.getFile()==null?null:dialog.getFiles()[0].toPath();
    }
    void save()throws IOException{
        prefs.setProperty("version",mc);
        prefs.setProperty("name",name.getText().strip());prefs.setProperty("java",runtime);
        prefs.setProperty("ram",memory.getSelectedItem().toString());prefs.remove("mode");prefs.setProperty("online",""+(mode.getSelectedIndex()==1));if(Auth.validClient(client.getText().strip())||client.getText().isBlank())prefs.setProperty("client",client.getText().strip());
        try(var stream=Files.newOutputStream(config)){prefs.store(stream,"MCLG");}
    }
    void launch(){
        if(busy)return;
        if(downloadsQueue.pending(mc)){show(12);message("请先完成或取消此实例的下载");return;}
        if(!Versions.installed(mc)){browseVersions();return;}
        String player=name.getText().strip(),bin=runtime;
        boolean online=mode.getSelectedIndex()==1;
        if(online&&client.getText().isBlank()){
            var input=new JTextField(31);
            if(JOptionPane.showConfirmDialog(frame,new Object[]{"首次登录需要已获准的微软应用 ID（Client ID）",input,
                "只填写公开 ID，切勿填写密码、密钥或验证码。"},"设置微软正版登录",JOptionPane.OK_CANCEL_OPTION)!=JOptionPane.OK_OPTION)return;
            client.setText(input.getText().strip());
        }
        String appId=client.getText().strip();
        int ram=(Integer)memory.getSelectedItem();
        try{
            if(!online&&!player.matches("[A-Za-z0-9_]{3,16}"))throw new IOException("昵称请用 3–16 位字母、数字或下划线");
            if(!Files.isExecutable(Path.of(bin))||!Path.of(bin).endsWith("bin/java"))throw new IOException("请在运行设置中重新选择 Java 25");
            if(online&&!Auth.validClient(appId)){show(5);throw new IOException("请在运行设置中填写正确的公开应用 ID（UUID）");}
            save();
        }catch(Exception e){error(e);return;}
        work("正在准备游戏…",()->{
            Management.ensureStopped(mc);
            var profile=active;
            Auth.Account account;
            List<String> args;
            if(online){
                message("等待微软账号授权，同时准备游戏…");
                var pool=Executors.newSingleThreadExecutor();
                try{
                    var preparation=pool.submit(()->prepare(profile,s->{}));
                    account=Auth.login(appId,frame);
                    syncOnLaunch(account);
                    message("正在完成游戏准备…");
                    preparation.get();
                    // Recheck fingerprints after the authorization window has closed.
                    args=prepare(profile,this::message);
                }finally{pool.shutdownNow();}
            }else{
                account=null;
                args=prepare(profile,this::message);
            }
            if(account!=null)SwingUtilities.invokeLater(()->{
                signedIn=null;readSkin();
                if(account.skinUrl!=null)onlineAppearance(account.skinUrl,account.name,account.slim);
            });
            message("正在启动 Minecraft…");
            var proc=start(args,player,account,bin,ram);
            message((online?account.name+"  ·  正版联机":"离线单人")+"    /    游戏运行中");
            return proc.waitFor();
        },code->{
            if(code==0)message("游戏已退出");
            else error(new IOException("游戏进程退出，代码 "+code+"。请在运行设置中查看日志。\n"+root.resolve("launch.log")));
        });
    }
    final Glass.Rail rail=new Glass.Rail();
    final JLabel skinName=label("",16,ink),skinModel=hint(""),face=new JLabel(),figure=new JLabel();
    final JLabel previewTitle=label(" ",16,ink),previewInfo=hint(" ");
    int currentPage;
    int skinTicket;
    Glass.Skin signedIn;
    final javax.swing.Timer skinTimer=new javax.swing.Timer(140,e->readSkin());
    void onlineAppearance(String url,String player,boolean thin){
        new SwingWorker<Glass.Skin,Void>(){
            protected Glass.Skin doInBackground()throws Exception{
                var image=Glass.onlineImage(url);
                return image==null?null:Glass.render(image,player,thin,thin?"账号 · 细胳膊":"账号 · 经典模型");
            }
            protected void done(){try{signedIn=get();readSkin();}catch(Exception ignored){}}
        }.execute();
    }
    void readSkin(){
        int ticket=++skinTicket;
        var folder=game;var version=active;var online=mode.getSelectedIndex()==1;var player=name.getText().strip();var account=signedIn;
        new SwingWorker<Glass.Skin,Void>(){
            protected Glass.Skin doInBackground(){
                var local=Glass.inspect(folder,online);
                if(local.body()!=null||local.title().equals("皮肤读取失败"))return local;
                if(!online)return Glass.defaultSkin(player,version,local.info());
                return account==null?local:account;
            }
            protected void done(){
                if(ticket!=skinTicket)return;
                try{displaySkin(get());}catch(Exception ignored){displaySkin(new Glass.Skin("皮肤读取失败","请重新导入 PNG",glyph(4),null));}
            }
        }.execute();
    }
    void displaySkin(Glass.Skin skin){
        skinName.setText(skin.title());skinName.setToolTipText(skin.title());
        skinModel.setText(skin.info());face.setIcon(skin.face());
        previewTitle.setText(skin.title());previewInfo.setText(skin.info());
        figure.setIcon(skin.body()!=null?skin.body():skin.face());
    }
    JPanel field(String caption,Component content){
        var p=panel(new BorderLayout(0,3));p.add(hint(caption),BorderLayout.NORTH);p.add(content);
        p.setBorder(new EmptyBorder(1,14,1,14));return p;
    }
    final Landscape backdrop=new Landscape();
    JPanel home(){
        var scene=backdrop;scene.setLayout(new BorderLayout());scene.setBorder(new EmptyBorder(24,26,24,26));
        var account=Glass.pane(13);
        var profile=label("",15,ink);
        skinTimer.setRepeats(false);
        name.getDocument().addDocumentListener(new javax.swing.event.DocumentListener(){
            public void changedUpdate(javax.swing.event.DocumentEvent e){skinTimer.restart();}
            public void insertUpdate(javax.swing.event.DocumentEvent e){skinTimer.restart();}
            public void removeUpdate(javax.swing.event.DocumentEvent e){skinTimer.restart();}
        });
        face.setForeground(muted);name.setColumns(10);name.setBorder(null);name.setOpaque(false);name.setForeground(ink);
        name.setFont(new Font("SansSerif",Font.BOLD,16));name.setToolTipText("点击修改离线昵称");
        var identity=panel(new BorderLayout());identity.add(profile,BorderLayout.WEST);identity.add(name);
        Glass.combo(mode);Glass.combo(choice);
        var baseRenderer=choice.getRenderer();
        choice.setRenderer((l,v,i,sel,focus)->baseRenderer.getListCellRendererComponent(l,v==null?"":i>=0?Loaders.display(v):Modpacks.isPack(v)?Modpacks.caption(v):Loaders.version(v),i,sel,focus));
        var details=panel(new GridLayout(1,3));
        details.add(field("玩家名称",identity));
        var login=field("登录方式",mode);login.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(0,1,0,1,new Color(0xcdd9e9)),login.getBorder()));details.add(login);
        var skin=panel(new BorderLayout(12,0));skin.setBorder(new EmptyBorder(0,18,0,4));
        var text=panel(new GridLayout(2,1));text.add(skinName);text.add(skinModel);
        skin.add(face,BorderLayout.WEST);skin.add(text);skin.add(label("›",20,muted),BorderLayout.EAST);
        skin.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));skin.setFocusable(true);
        skin.getAccessibleContext().setAccessibleName("当前皮肤，打开角色外观");
        var click=new MouseAdapter(){public void mouseClicked(MouseEvent e){if(SwingUtilities.isLeftMouseButton(e)&&tabs.get(4).isEnabled())show(4);}};
        skin.addMouseListener(click);skinName.addMouseListener(click);
        skin.registerKeyboardAction(e->{if(tabs.get(4).isEnabled())show(4);},KeyStroke.getKeyStroke("ENTER"),JComponent.WHEN_FOCUSED);
        details.add(skin);account.add(details);scene.add(account,BorderLayout.NORTH);
        mode.addActionListener(e->syncMode(profile));syncMode(profile);
        var foot=Glass.pane(12);
        var version=panel(new BorderLayout(14,0));
        var block=new JLabel(new ImageIcon(Landscape.logo().getScaledInstance(46,46,Image.SCALE_SMOOTH)));
        version.add(block,BorderLayout.WEST);
        var v=panel(new GridLayout(2,1));
        choice.addActionListener(e->{if(!changing&&!busy&&choice.getSelectedItem()!=null&&!mc.equals(choice.getSelectedItem()))switchTo((String)choice.getSelectedItem());});
        var selector=panel(new BorderLayout());selector.add(instanceLabel,BorderLayout.WEST);
        choice.setPreferredSize(new Dimension(178,25));selector.add(choice);
        v.add(selector);v.add(edition);
        version.add(v);foot.add(version);
        go.setIcon(glyph(6));go.setIconTextGap(9);go.setFont(new Font("SansSerif",1,17));go.setPreferredSize(new Dimension(174,52));
        var folder=button("",()->open(game));folder.setIcon(glyph(3));folder.setToolTipText("打开游戏目录");folder.setPreferredSize(new Dimension(52,52));
        folder.getAccessibleContext().setAccessibleName("游戏目录");folder.setBackground(new Color(220,230,247));
        var actions=panel(new FlowLayout(FlowLayout.RIGHT,10,0));actions.add(folder);
        var launchBox=panel(new BorderLayout(0,4));
        var email=label(AUTHOR,12,ink);email.setHorizontalAlignment(SwingConstants.CENTER);
        email.setToolTipText("作者邮箱");
        launchBox.add(email,BorderLayout.NORTH);launchBox.add(go);actions.add(launchBox);
        foot.add(actions,BorderLayout.EAST);scene.add(foot,BorderLayout.SOUTH);return scene;
    }
    void syncMode(JLabel profile){
        boolean online=mode.getSelectedIndex()==1;
        profile.setText(online?"微软账号":"");profile.setVisible(online);
        name.setVisible(!online);go.setText(!Versions.installed(mc)?"下载版本":online?"登录并启动":"启动游戏");
        readSkin();
    }
    // A background recommendation request should never block version installation.
    int searchId;
    void popular(){
        int k=kind.getSelectedIndex(),request=++searchId;
        String current=mc;
        description.setText("正在读取热门项目…");
        new SwingWorker<List<Hit>,Void>(){
            protected List<Hit> doInBackground()throws Exception{return search(k,"");}
            protected void done(){
                if(request!=searchId||!mc.equals(current)||kind.getSelectedIndex()!=k)return;
                try{
                    var items=get();pages(0,items.size());hits.setListData(items.toArray(Hit[]::new));
                    items.forEach(h->loadIcon(h,hits));
                    if(!items.isEmpty())hits.setSelectedIndex(0);else description.setText("未找到匹配项目");
                }catch(Exception ex){description.setText("暂时无法读取热门项目，点击搜索重试。");}
            }
        }.execute();
    }
    int resultPage;
    final JButton prevPage=button("上一页",()->{if(!busy&&resultPage>0)searchPage(resultPage-1);});
    final JButton nextPage=button("下一页",()->{if(!busy)searchPage(resultPage+1);});
    final JComboBox<String> targetVersion=new JComboBox<>();
    void pages(int index,int count){
        resultPage=index;prevPage.setEnabled(index>0);nextPage.setEnabled(count>=50);
    }
    void searchNow(){searchPage(0);}
    void searchPage(int page){
        searchId++;
        if(!Versions.installed(mc)&&kind.getSelectedIndex()!=3){browseVersions();return;}
        int k=kind.getSelectedIndex();String q=query.getText().strip();
        work("正在查询 Modrinth…",()->search(k,q,page),items->{
            if(k!=kind.getSelectedIndex()){message("分类已切换，请重新搜索");return;}
            pages(page,items.size());hits.setListData(items.toArray(Hit[]::new));items.forEach(h->loadIcon(h,hits));if(!items.isEmpty())hits.setSelectedIndex(0);
            message(items.isEmpty()?"没有匹配项目，请更换关键词":"第 "+(page+1)+" 页 · "+items.size()+" 个项目");
        });
    }
    void download(){
        var hit=hits.getSelectedValue();int k=kind.getSelectedIndex();
        if(hit==null){message("请先搜索并选择一个项目");return;}
        work("正在读取可用版本…",()->history(hit.id(),k),rows->{
            boolean compatible=fits(rows.get(0).data(),k);
            String range=rows.get(0).data().getAsJsonArray("game_versions").toString();
            message(k==3?"找到 "+rows.size()+" 个整合包版本":compatible?"找到 "+rows.size()+" 个兼容版本":"当前版本不兼容，仅展示最新版");
            var dialog=new JDialog(frame,"资源详情 · "+hit.title(),true);
            var body=new JPanel(new BorderLayout(0,14));body.setBackground(bg);
            body.setBorder(new EmptyBorder(20,22,18,22));
            var list=new JList<>(rows.toArray(ReleaseFile[]::new));
            list.setCellRenderer((l,r,i,sel,f)->{
                String name=(i==0?"最新  ·  ":"")+r.title()+(k!=3&&r.hasRequired()?"    ·    有前置":"");
                String info=k==3?"MC "+r.tags("game_versions")+"    ·    "+r.tags("loaders")+"    ·    "+r.date().substring(0,10):r.info();
                return item(name,DownloadProgress.format(r.size(k))+"    ·    "+info,icons.get(hit.icon()),sel);
            });
            var desc=new JTextArea(hit.desc(),3,44);desc.setEditable(false);desc.setLineWrap(true);desc.setWrapStyleWord(true);
            desc.setOpaque(false);desc.setForeground(muted);
            var top=stack(title(hit.title()),hint(hit.author()+(k==3?"   /   整合包   /   独立实例":"   /   Minecraft "+Loaders.version(mc)+"   /   "+loader(k))),desc,label(compatible?"可下载版本  ·  "+rows.size():"仅展示最新版 · 适用 MC "+range,16,compatible?ink:Color.RED.darker()));
            body.add(top,BorderLayout.NORTH);body.add(scroll(list));list.setSelectedIndex(0);
            body.add(row(button("返回",dialog::dispose),compatible?primary("下载所选版本",()->{
                var selected=list.getSelectedValue();if(selected==null)return;
                dialog.dispose();if(k==3)confirmModpack(selected);else confirmFiles(selected,k);
            }):hint("当前 Minecraft 不兼容，请切换版本后下载。"),hint(k==3?"以整合包名称新建实例，保留已有游戏。":compatible?"安装前会检查前置依赖。":"")),BorderLayout.SOUTH);
            dialog.setContentPane(body);dialog.setSize(640,560);dialog.setLocationRelativeTo(frame);dialog.setVisible(true);
        });
    }
    void confirmModpack(ReleaseFile selected){
        enqueue(DownloadQueue.Request.manifest(selected));
    }
    void confirmPlan(DownloadQueue.Job job){
        if(job.state!=DownloadQueue.State.CONFIRM)return;
        work("读取已下载的整合包清单…",()->{
            String hash=Modpacks.digest(Modpacks.archive(job.request.pack().data()));
            var path=cache.resolve("downloads/"+hash);
            if(!valid(path,hash))throw new IOException("清单已被移除或改变，请取消任务后重新下载。");
            return Modpacks.parse(path,hash);
        },plan->{
            if(job.state!=DownloadQueue.State.CONFIRM)return;
            String profile=Loaders.display(plan.baseId())+" "+plan.loader();
            var title=label(plan.info().title()+"  ·  "+plan.info().version(),17,ink);
            var content=new Object[]{title,hint("Minecraft "+profile),
                label("模组 "+plan.count("mods")+"     光影 "+plan.count("shaderpacks")+"     资源包 "+plan.count("resourcepacks"),15,green),
                hint("整合包资源合计 "+DownloadProgress.sum(plan.parts().stream().mapToLong(Modpacks.Part::size))+"（不含游戏本体）"),
                hint("将新建独立实例，保留所有现有实例和存档。"),
                hint("包含客户端可选文件和作者配置。仅安装你信任的整合包。")};
            if(JOptionPane.showOptionDialog(frame,content,"安装整合包",JOptionPane.YES_NO_OPTION,JOptionPane.PLAIN_MESSAGE,
                null,new Object[]{"新建并安装","稍后决定"},"新建并安装")!=0){message("可在下载管理中继续安装");return;}
            downloadsQueue.confirm(job,plan);show(12);
        });
    }
    final JList<String> modpacks=new JList<>();
    final JLabel modpackStats=hint(" ");
    void refreshModpacks(){
        try{
            var ids=Versions.local().stream().filter(Modpacks::isPack).toArray(String[]::new);
            modpacks.setListData(ids);
            if(Modpacks.isPack(mc))modpacks.setSelectedValue(mc,true);
            else if(ids.length>0)modpacks.setSelectedIndex(0);
            modpackStats.setText(ids.length==0?"还没有整合包。点击「下载整合包」选择第一个。":"已安装 "+ids.length+" 个整合包    ·    每次下载都会创建新实例");
        }catch(Exception e){error(e);}
    }
    void browseModpacks(){
        if(busy){message("请等待当前操作结束");return;}
        query.setText("");kind.setSelectedIndex(3);
        downloadsPane.setSelectedIndex(0);show(1);
    }
    void removeModpack(String id){
        if(id==null||!Modpacks.isPack(id)||busy)return;
        if(downloadsQueue.pending(id)){show(12);message("请先完成或取消此实例的下载");return;}
        if(!confirmTrash("移除整合包",label(Modpacks.caption(id),17,ink),hint(Modpacks.details(id)),
            hint("将此实例连同世界、配置、外观和所有资源一起移到废纸篓。"),hint("其他实例不受影响。")))return;
        try{
            Management.ensureStopped(id);
            Path dir=Versions.directory(id);
            if(Files.isSymbolicLink(dir)||!Versions.installed(id))throw new IOException("实例已变化，请刷新");
            Management.moveToTrash(dir);
            prefs.remove("linked."+id);
            prefs.keySet().removeIf(k->k.toString().startsWith("syncSkin."+id+"."));
            if(id.equals(mc))Versions.select(Versions.local().stream().findFirst().orElse("26.1"));
            syncVersion();save();refreshModpacks();refreshLocal();message("整合包实例已移到废纸篓");
        }catch(Exception e){error(e);refreshModpacks();}
    }
    JPanel modpackPage(){
        modpacks.setCellRenderer((l,id,i,selected,focus)->{
            var p=item(Modpacks.caption(id),Modpacks.details(id),null,selected);
            p.add(label(id.equals(mc)?"当前实例":"已安装",14,id.equals(mc)?green:muted),BorderLayout.EAST);return p;
        });
        modpacks.addMouseListener(new MouseAdapter(){public void mouseClicked(MouseEvent e){
            if(e.getClickCount()==2&&SwingUtilities.isLeftMouseButton(e))switchTo(modpacks.getSelectedValue());
        }});
        bindDelete(modpacks,()->removeModpack(modpacks.getSelectedValue()));
        var p=panel(new BorderLayout(0,10));
        p.add(stack(title("整合包管理"),modpackStats,row(primary("下载整合包",this::browseModpacks),button("刷新",this::refreshModpacks))),BorderLayout.NORTH);
        p.add(scroll(modpacks));
        p.add(row(primary("使用此整合包",()->switchTo(modpacks.getSelectedValue())),button("打开游戏目录",()->{
            String id=modpacks.getSelectedValue();if(id!=null)open(Versions.directory(id).resolve("game"));
        }),danger("移除整合包",()->removeModpack(modpacks.getSelectedValue()))),BorderLayout.SOUTH);
        return p;
    }
    void updateCategory(){
        boolean pack=kind.getSelectedIndex()==3;
        targetVersion.setEnabled(!pack&&Versions.installed(mc));
        listing.setText(pack?"整合包将新建游戏实例":Loaders.type(mc).equals("vanilla")?"原版仅支持资源包":"Modrinth  ·  "+Loaders.label(mc));
    }
    void confirmFiles(ReleaseFile selected,int k){
        work("正在检查前置依赖…",()->{
            Management.ensureStopped(mc);
            return proposal(selected.data(),k,Catalog::api);
        },this::showInstall);
    }
    void showInstall(Proposal plan){
        int required=plan.required().size()-1;
        boolean offer=!plan.suggested().isEmpty();
        String ask=required>0?"此资源有依赖性，是否一并下载？":offer?"此光影需要加载模组，是否一并下载？":"是否安装所选版本？";
        var body=new ArrayList<Object>();
        body.add(label(ask,18,ink));
        body.add(hint(instanceName(mc)+"    ·    "+(required>0?"含 "+required+" 个必需前置":"所选资源")));
        var rows=new JTextArea(Math.min(10,2+plan.required().size()+plan.suggested().size()),41);
        rows.setEditable(false);
        rows.setFont(new Font(Font.SANS_SERIF,Font.PLAIN,14));rows.setForeground(ink);
        rows.setMargin(new Insets(9,10,9,10));
        var include=new JCheckBox("同时安装推荐的 Iris 及其必需前置",true);
        Runnable render=()->{
            var names=new StringBuilder();int index=0;
            for(var file:plan.pick(offer&&include.isSelected())){
                String role=index==0?"所选":index<=required?"必需":"推荐";
                names.append(role).append("    ").append(Catalog.labels[file.kind()]).append("    ").append(DownloadProgress.format(file.size())).append("    ").append(file.name()).append("\n");
                index++;
            }
            names.append("合计    ").append(DownloadProgress.sum(plan.pick(offer&&include.isSelected()).stream().mapToLong(Download::size)));
            rows.setText(names.toString());rows.setCaretPosition(0);
        };
        render.run();
        body.add(new JScrollPane(rows));
        if(offer){include.addActionListener(e->render.run());body.add(include);}
        if(!plan.note().isBlank()){
            var note=new JTextArea(plan.note(),2,41);
            note.setEditable(false);note.setLineWrap(true);note.setWrapStyleWord(true);
            note.setOpaque(false);note.setForeground(ink);note.setFont(new Font(Font.SANS_SERIF,Font.BOLD,14));
            body.add(note);
        }
        body.add(hint("相同文件会复用。停用的同名包可恢复，同 ID 模组会备份并启用所选版本。"));
        Object[] actions={"安装","取消"};
        if(JOptionPane.showOptionDialog(frame,body.toArray(),"确认安装",JOptionPane.DEFAULT_OPTION,
                JOptionPane.PLAIN_MESSAGE,null,actions,actions[0])!=0){message("已取消安装");return;}
        var files=plan.pick(offer&&include.isSelected());
        enqueue(DownloadQueue.Request.files(mc,files));
    }
    JPanel item(String title,String subtitle,Icon icon,boolean selected){
        JPanel p=new JPanel(new BorderLayout(14,0));p.setBackground(selected?mint:white);
        p.setBorder(new EmptyBorder(7,12,7,16));p.add(new JLabel(icon==null?fallback(title):icon),BorderLayout.WEST);
        var texts=panel(new GridLayout(2,1));texts.add(label(title,16,ink));texts.add(hint(subtitle));p.add(texts);return p;
    }
    JScrollPane scroll(JList<?> list){
        list.setFixedCellHeight(64);list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        var sc=new JScrollPane(list);sc.setBorder(BorderFactory.createLineBorder(new Color(0xe4eaf0)));return sc;
    }
    final JLabel instanceLabel=label("Minecraft  ",17,ink),edition=hint(""),listing=hint(" "),directoryLabel=hint(" "),folderTitle=label(" ",17,ink);
    final JComboBox<String> choice=new JComboBox<>();
    final JList<Versions.Release> versions=new JList<>();
    final JTextField findVersion=new JTextField(13);
    final JButton installVersion=primary("下载并使用",this::getVersion);
    final JTabbedPane downloadsPane=new JTabbedPane();
    final JLabel versionCount=hint("");
    List<Versions.Release> releases=List.of();
    boolean changing,loading;
    static String instanceName(String id){
        return (Modpacks.isPack(id)?"":"Minecraft ")+Loaders.display(id);
    }
    void syncVersion()throws IOException{
        changing=true;
        try{
            targetVersion.removeAllItems();
            choice.removeAllItems();
            for(String id:Versions.local()){choice.addItem(id);targetVersion.addItem(id);}targetVersion.setSelectedItem(mc);
            choice.setSelectedItem(mc);
        }finally{changing=false;}
        boolean present=Versions.installed(mc);
        if(present)warm(active);
        choice.setVisible(present);
        instanceLabel.setVisible(!Modpacks.isPack(mc));
        choice.setToolTipText(present?Loaders.display(mc):null);
        edition.setText(present?(Modpacks.isPack(mc)?Modpacks.details(mc):"Java 版    ·    "+Loaders.label(mc)+" "+active.loader()):"尚未安装游戏");
        go.setText(!present?"下载版本":mode.getSelectedIndex()==1?"登录并启动":"启动游戏");
        for(int i:new int[]{2,3,4,7,8})tabs.get(i).setEnabled(present);
        if(!present)kind.setSelectedIndex(3);
        installVersion.setText("选择加载器");
        boolean plain=Loaders.type(mc).equals("vanilla");
        if(plain&&kind.getSelectedIndex()<2)kind.setSelectedIndex(2);
        updateCategory();
        pages(0,0);
        tabs.get(2).setEnabled(present&&!plain);tabs.get(4).setEnabled(present);
        folderTitle.setText(Loaders.display(mc)+" 独立目录");directoryLabel.setText(root.toString());
        searchId++;hits.setListData(new Hit[0]);description.setText(kind.getSelectedIndex()==3?"浏览热门整合包，或输入名称搜索":"搜索适用于 "+Loaders.version(mc)+" 的内容");
        filter.setText("");installed=List.of();filterMods();generation++;
        updateLook();slim.setSelected(Files.exists(game.resolve("looks/slim")));

        versions.repaint();
    }
    void switchTo(String id){switchTo(id,0);}
    void switchTo(String id,int view){
        if(busy||id==null)return;
        try{
            boolean fromVanilla=Loaders.type(mc).equals("vanilla");
            Versions.select(id);
            if(fromVanilla&&kind.getSelectedIndex()!=3&&!Loaders.type(id).equals("vanilla"))kind.setSelectedIndex(0);
            syncVersion();save();show(view);message("当前实例   "+instanceName(id));if(view==1&&!query.getText().isBlank())searchNow();
        }catch(Exception e){error(e);}
    }
    void getVersion(){
        var r=versions.getSelectedValue();
        if(r==null||busy)return;
        String[] options=new String[4];
        for(int i=0;i<4;i++){
            String id=Loaders.key(r.id(),Loaders.TYPES[i]);
            options[i]=(i==3?"不使用加载器（原版）":Loaders.LABELS[i])+(Versions.installed(id)?" · 已安装":"");
        }
        var pick=new JComboBox<>(options);pick.setSelectedIndex(List.of(Loaders.TYPES).indexOf(Loaders.type(mc)));
        var dialog=new JDialog(frame,"安装 Minecraft",true);
        var note=hint(" ");
        var confirm=primary("创建新实例",()->{
            dialog.dispose();
            installOrSwitch(r,Loaders.TYPES[pick.getSelectedIndex()]);
        });
        Runnable refresh=()->{
            String id=Loaders.key(r.id(),Loaders.TYPES[pick.getSelectedIndex()]);
            boolean exists=Versions.installed(id);
            note.setText(exists?"此组合已安装，不能重复创建。可切换到已有实例。":"独立保存模组、资源包、光影和存档，不从其他实例复制。");
            confirm.setText(exists?"切换到已有实例":"创建新实例");
        };
        pick.addActionListener(e->refresh.run());refresh.run();
        var body=stack(label("Minecraft "+r.id(),20,ink),row(hint("模组加载器"),pick),note,
            hint("Forge 和 NeoForge 使用官方安装器。各实例可单独设置皮肤和披风。"),
            row(button("取消",dialog::dispose),confirm));
        body.setOpaque(true);body.setBackground(bg);body.setBorder(new EmptyBorder(22,24,10,24));
        dialog.setContentPane(body);dialog.getRootPane().setDefaultButton(confirm);
        dialog.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);
        dialog.pack();dialog.setLocationRelativeTo(frame);dialog.setVisible(true);
    }
    void installOrSwitch(Versions.Release r,String type){
        String id=Loaders.key(r.id(),type);
        if(Versions.installed(id)){switchTo(id);return;}
        enqueue(DownloadQueue.Request.version(r,id));
    }
    String installedTypes(String version){
        var tags=new ArrayList<String>();
        for(String t:Loaders.TYPES){
            String id=Loaders.key(version,t);
            if(Versions.installed(id))tags.add(Loaders.label(id));
        }
        return tags.isEmpty()?"选择加载器":String.join(" / ",tags);
    }
    void filterVersions(){
        String q=findVersion.getText().strip();
        var rows=releases.stream().filter(r->r.id().startsWith(q)).toArray(Versions.Release[]::new);
        versions.setListData(rows);if(rows.length>0)versions.setSelectedIndex(0);
        versionCount.setText(rows.length+" 个正式版");
        installVersion.setEnabled(!busy&&rows.length>0);
    }
    void loadVersions(){
        if(loading)return;
        loading=true;versionCount.setText("读取中…");
        new SwingWorker<List<Versions.Release>,Void>(){
            protected List<Versions.Release> doInBackground()throws Exception{return Versions.releases();}
            protected void done(){
                loading=false;
                try{releases=get();filterVersions();}
                catch(Exception ex){
                    try{releases=Versions.saved();filterVersions();versionCount.setText("缓存列表");}
                    catch(Exception missing){versionCount.setText("加载失败");error(ex);}
                }
            }
        }.execute();
    }
    JPanel versionPage(){
        var icon=new ImageIcon(Landscape.logo().getScaledInstance(42,42,Image.SCALE_SMOOTH));
        versions.setCellRenderer((l,r,i,selected,focus)->{
            var p=item("Minecraft  "+r.id(),"正式版    ·    "+r.date(),icon,selected);
            var tag=label(installedTypes(r.id()),14,green);
            p.add(tag,BorderLayout.EAST);return p;
        });
        versions.addMouseListener(new MouseAdapter(){public void mouseClicked(MouseEvent e){
            int idx=versions.locationToIndex(e.getPoint());
            if(idx>=0&&versions.getCellBounds(idx,idx).contains(e.getPoint())&&SwingUtilities.isLeftMouseButton(e)&&e.getClickCount()==1)getVersion();
        }});
        versions.addListSelectionListener(e->{
            var row=versions.getSelectedValue();
            installVersion.setText("选择加载器");
            installVersion.setEnabled(!busy&&row!=null);
        });
        findVersion.getDocument().addDocumentListener(new javax.swing.event.DocumentListener(){
            public void insertUpdate(javax.swing.event.DocumentEvent e){filterVersions();}
            public void removeUpdate(javax.swing.event.DocumentEvent e){filterVersions();}
            public void changedUpdate(javax.swing.event.DocumentEvent e){filterVersions();}
        });
        var page=panel(new BorderLayout(0,10));
        page.add(row(hint("版本号"),findVersion,button("刷新列表",this::loadVersions),versionCount),BorderLayout.NORTH);
        page.add(scroll(versions));
        page.add(row(installVersion,hint("Fabric、Forge、NeoForge 和原版分别保存世界和资源。")),BorderLayout.SOUTH);
        return page;
    }
    JPanel downloads(){
        var page=panel(new BorderLayout(0,12));
        var head=panel(new BorderLayout());head.add(title("下载中心"));
        var source=new JComboBox<>(DownloadSources.OPTIONS);
        source.setSelectedIndex(DownloadSources.preference);
        source.addActionListener(e->{
            DownloadSources.select(source.getSelectedIndex());
            prefs.setProperty("downloadPriority",String.valueOf(DownloadSources.preference));
            try{save();}catch(IOException problem){error(problem);}
        });
        source.setToolTipText("自动比较文件传输速度，变慢时切换。手动优先级仅用于 Minecraft，其他资源始终自动测速。");
        head.add(row(hint("下载源 · 官方 / BMCLAPI / MCIM"),source),BorderLayout.EAST);
        page.add(head,BorderLayout.NORTH);
        downloadsPane.addTab("模组、光影、资源包与整合包",contentPage());
        downloadsPane.addTab("Minecraft 版本",versionPage());
        downloadsPane.addChangeListener(e->{
            if(downloadsPane.getSelectedIndex()==1&&releases.isEmpty())loadVersions();
            if(downloadsPane.getSelectedIndex()==0&&hits.getModel().getSize()==0&&!busy){if(query.getText().isBlank())popular();else searchNow();}
        });
        page.add(downloadsPane);return page;
    }
    final JList<String> installedList=new JList<>();
    final JLabel versionStats=hint(" ");
    final PackPage shaders=new PackPage(1,"光影");
    final PackPage resources=new PackPage(2,"资源包");
    JButton danger(String caption,Runnable action){
        var b=button(caption,action);tint(b,2);return b;
    }
    boolean confirmTrash(String title,Object... prompt){
        return JOptionPane.showOptionDialog(frame,prompt,title,JOptionPane.YES_NO_OPTION,JOptionPane.WARNING_MESSAGE,
            null,new Object[]{"移到废纸篓","取消"},"取消")==0;
    }
    void browseVersions(){
        downloadsPane.setSelectedIndex(1);show(1);
        if(releases.isEmpty())loadVersions();
    }
    void refreshLocal(){
        try{
            var ids=Versions.local();
            installedList.setListData(ids.toArray(String[]::new));
            installedList.setSelectedValue(mc,true);
            versionStats.setText(ids.isEmpty()?"暂无已安装的版本，请点击「下载版本」。":"已安装 "+ids.size()+" 个版本    ·    各版本使用独立的存档和模组");
        }catch(Exception e){error(e);}
    }
    void selectLocal(){
        String id=installedList.getSelectedValue();
        if(id==null){message("请选择一个已安装的版本");return;}
        if(busy){message("当前操作结束后可以切换版本");return;}
        switchTo(id);
    }
    void deleteVersion(){
        String id=installedList.getSelectedValue();
        if(id==null){message("请选择要删除的版本");return;}
        if(busy){message("请先退出游戏或等待当前操作结束");return;}
        if(downloadsQueue.pending(id)){show(12);message("请先完成或取消此实例的下载");return;}
        if(Modpacks.isPack(id)){removeModpack(id);return;}
        var all=new JCheckBox("同时移除本版本的全部游戏数据（包括世界、模组、光影、资源包和外观）");
        if(!confirmTrash("删除版本",label("删除 Minecraft "+Loaders.display(id)+" 的安装？",17,ink),
            hint("默认只移除客户端、版本信息与生成的游戏缓存。重新安装可继续使用原存档。"),
            hint("其他版本和共享资源不会删除。"),all))return;
        try{
            Management.uninstall(id,all.isSelected());
            if(all.isSelected()){
                prefs.remove("linked."+id);
                prefs.keySet().removeIf(k->k.toString().startsWith("syncSkin."+id+".")&&Auth.validClient(k.toString().substring(("syncSkin."+id+".").length())));
            }
            String next=Versions.local().stream().findFirst().orElse("26.1");
            if(id.equals(mc))Versions.select(next);
            syncVersion();save();refreshLocal();
            message("已移到废纸篓   ·   Minecraft "+id+(all.isSelected()?" 和游戏数据":"，已保留游戏数据"));
        }catch(Exception e){error(e);refreshLocal();}
    }
    void bindDelete(JList<?> list,Runnable action){
        for(String key:List.of("BACK_SPACE","DELETE"))list.getInputMap().put(KeyStroke.getKeyStroke(key),"trash");
        list.getActionMap().put("trash",new AbstractAction(){public void actionPerformed(ActionEvent e){action.run();}});
    }
    JPanel localPage(){
        var icon=new ImageIcon(Landscape.logo().getScaledInstance(44,44,Image.SCALE_SMOOTH));
        installedList.setCellRenderer((l,id,i,selected,focus)->{
            var p=Modpacks.isPack(id)?item(Modpacks.caption(id),Modpacks.details(id),icon,selected):
                item("Minecraft  "+Loaders.version(id),"Java 版    ·    "+Loaders.label(id),icon,selected);
            p.add(label(id.equals(mc)?"当前版本":"已安装",14,id.equals(mc)?green:muted),BorderLayout.EAST);return p;
        });
        installedList.addMouseListener(new MouseAdapter(){public void mouseClicked(MouseEvent e){
            if(e.getClickCount()==2&&SwingUtilities.isLeftMouseButton(e))selectLocal();
        }});
        bindDelete(installedList,this::deleteVersion);
        var p=panel(new BorderLayout(0,10));
        p.add(stack(title("版本管理"),versionStats,row(primary("下载版本",this::browseVersions),button("刷新",this::refreshLocal))),BorderLayout.NORTH);
        p.add(scroll(installedList));
        p.add(row(primary("使用此版本",this::selectLocal),danger("删除版本",this::deleteVersion),hint("整合包移除时包含世界和个人文件")),BorderLayout.SOUTH);return p;
    }
    void checkResources(int type){
        if(busy){message("请先退出游戏或等待当前操作结束");return;}
        if(!Versions.installed(mc)){message("请先安装并选择游戏实例");return;}
        work("正在检测"+Catalog.labels[type]+"更新…",
             ()->ResourceUpdates.check(type,ResourceUpdates.MODRINTH,this::message),this::showResourceUpdates);
    }
    void showResourceUpdates(ResourceUpdates.Scan scan){
        String category=Catalog.labels[scan.kind()];
        boolean empty=scan.offers().isEmpty();
        String result=!empty?"检测到资源更新，是否安装新版本？":
            scan.checked()==0?"没有可检测的"+category:scan.skipped().isEmpty()?"已安装的"+category+"均为最新兼容版本":"未找到可安装的"+category+"更新";
        var body=new ArrayList<Object>();
        body.add(label(result,18,ink));
        body.add(hint(instanceName(scan.instance())+"    ·    已检测 "+scan.checked()+" 个"+category+
            (empty?"":"    ·    "+scan.offers().size()+" 个可更新")));
        var toggles=new ArrayList<JCheckBox>();
        if(!empty){
            var rows=new JPanel();rows.setLayout(new BoxLayout(rows,BoxLayout.Y_AXIS));rows.setBackground(white);
            for(var offer:scan.offers()){
                var current=offer.main().old();
                var toggle=new JCheckBox(current.name()+(current.enabled()?"":"    ·    已停用"),true);
                toggle.putClientProperty("html.disable",Boolean.TRUE);
                toggle.setFont(new Font(Font.SANS_SERIF,Font.BOLD,14));toggle.setForeground(ink);
                toggle.setOpaque(false);toggle.setToolTipText(offer.main().file().name());toggles.add(toggle);
                var row=panel(new BorderLayout(0,2));
                row.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(0,0,1,0,bg),new EmptyBorder(6,9,9,15)));
                row.add(toggle,BorderLayout.NORTH);
                var details=panel(new GridLayout(0,1,0,3));details.setBorder(new EmptyBorder(0,26,0,0));
                details.add(label(offer.current()+"    →    "+offer.next()+"   ·   "+DownloadProgress.sum(offer.files().stream().filter(c->!c.reuse()).mapToLong(c->c.file().size())),14,green));
                for(var dep:offer.files().subList(1,offer.files().size())){
                    details.add(hint((dep.reuse()?"沿用前置":"一并安装前置")+"    "+dep.file().name()+(dep.enable()?"":"   （停用）")));
                }
                row.add(details);rows.add(row);
            }
            var list=new JScrollPane(rows);
            list.getVerticalScrollBar().setUnitIncrement(22);
            list.setPreferredSize(new Dimension(576,Math.min(275,rows.getPreferredSize().height+24)));
            body.add(list);
        }
        if(scan.kind()==0&&!scan.details().isEmpty()){
            var report=new JTextArea(String.join("\n",scan.details()),Math.min(6,scan.details().size()+1),44);
            report.setEditable(false);report.setCaretPosition(0);
            var pane=new JScrollPane(report);pane.setVisible(false);
            var show=new JCheckBox("查看全部检测结果（含前置和已停用模组）");
            show.addActionListener(e->{
                pane.setVisible(show.isSelected());
                var dialog=SwingUtilities.getWindowAncestor(show);
                dialog.pack();dialog.setLocationRelativeTo(frame);
            });
            body.add(show);body.add(pane);
        }
        if(!scan.skipped().isEmpty()){
            body.add(hint("以下项目已跳过"));
            var reasons=new JTextArea(String.join("\n",scan.skipped()),Math.min(4,scan.skipped().size()+1),42);
            reasons.setLineWrap(true);reasons.setWrapStyleWord(true);reasons.setEditable(false);
            reasons.setMargin(new Insets(6,8,6,8));reasons.setForeground(muted);reasons.setCaretPosition(0);
            body.add(new JScrollPane(reasons));
        }
        if(empty){
            message(result);
            JOptionPane.showMessageDialog(frame,body.toArray(),category+" · 检测更新",JOptionPane.PLAIN_MESSAGE);
            return;
        }
        body.add(hint("仅安装勾选项及所列前置。保留启停状态，旧文件备份在实例的 resource-backups 目录。"));
        Object[] actions={"安装","取消"};
        if(JOptionPane.showOptionDialog(frame,body.toArray(),category+" · 检测更新",JOptionPane.DEFAULT_OPTION,
                JOptionPane.PLAIN_MESSAGE,null,actions,actions[0])!=0){message("已取消更新");return;}
        var selected=new ArrayList<ResourceUpdates.Offer>();
        for(int i=0;i<toggles.size();i++)if(toggles.get(i).isSelected())selected.add(scan.offers().get(i));
        if(selected.isEmpty()){message("未选择更新项目");return;}
        enqueue(DownloadQueue.Request.updates(scan.instance(),category,selected));
    }
    final class PackPage {
        final int type;
        final String title;
        final JList<Management.Pack> list=new JList<>();
        final JTextField query=new JTextField(14);
        final JLabel stats=hint(" ");
        List<Management.Pack> packs=List.of();
        int request;
        PackPage(int type,String title){this.type=type;this.title=title;}
        void apply(){
            String q=query.getText().strip().toLowerCase(Locale.ROOT);
            list.setListData(packs.stream().filter(p->p.title().toLowerCase(Locale.ROOT).contains(q)).toArray(Management.Pack[]::new));
            stats.setText(instanceName(mc)+"    /    "+(packs.isEmpty()?"暂无"+title:"共 "+packs.size()+" 个    ·    游戏可见 "+packs.stream().filter(Management.Pack::enabled).count()+" 个"));
        }
        void reload(){
            int n=++request;Path dir=game;
            packs=List.of();apply();stats.setText("正在读取"+title+"…");
            new SwingWorker<List<Management.Pack>,Void>(){
                protected List<Management.Pack> doInBackground()throws Exception{return Management.packs(dir,type);}
                protected void done(){
                    if(n!=request||!dir.equals(game))return;
                    try{packs=get();apply();}catch(Exception e){stats.setText("读取失败");error(e);}
                }
            }.execute();
        }
        void change(boolean delete){
            var pack=list.getSelectedValue();
            if(pack==null){message("请选择"+title);return;}
            if(busy){message("请先退出游戏或等待当前操作结束");return;}
            if(delete&&!confirmTrash("删除"+title,label("将所选"+title+"移到废纸篓？",17,ink),
                hint(instanceName(mc)+"    /    "+pack.title()),hint(pack.folder()?"将移除整个包文件夹及其内容。":"仅移除这个 ZIP，不影响其他文件。")))return;
            try{
                Management.ensureStopped(mc);
                if(delete)pack.trash();else pack.flip();
                message(pack.title()+(delete?" 已移到废纸篓":pack.enabled()?" 已停用":" 已恢复，请在游戏内选择"));
            }catch(Exception e){error(e);}
            reload();
        }
        void add(){
            kind.setSelectedIndex(type);MCLG.this.query.setText("");hits.setListData(new Hit[0]);
            downloadsPane.setSelectedIndex(0);show(1);
        }
        JPanel page(){
            list.setCellRenderer((l,pack,i,selected,focus)->{
                String info=pack.folder()?"文件夹":String.format(Locale.ROOT,"ZIP    ·    %.2f MB",pack.size()/1048576.0);
                var p=item(pack.title(),info,pack.icon(),selected);
                var sw=hint(pack.enabled()?"可用":"停用");sw.setIcon(toggle(pack.enabled()));sw.setHorizontalTextPosition(SwingConstants.LEFT);sw.setIconTextGap(10);
                p.add(sw,BorderLayout.EAST);return p;
            });
            query.getDocument().addDocumentListener(new javax.swing.event.DocumentListener(){
                public void insertUpdate(javax.swing.event.DocumentEvent e){apply();}
                public void removeUpdate(javax.swing.event.DocumentEvent e){apply();}
                public void changedUpdate(javax.swing.event.DocumentEvent e){apply();}
            });
            list.addMouseListener(new MouseAdapter(){public void mouseClicked(MouseEvent e){
                int i=list.locationToIndex(e.getPoint());
                if(i>=0&&SwingUtilities.isLeftMouseButton(e)&&list.getCellBounds(i,i).contains(e.getPoint())&&
                    (e.getX()>list.getWidth()-108?e.getClickCount()==1:e.getClickCount()==2)){list.setSelectedIndex(i);change(false);}
            }});
            bindDelete(list,()->change(true));
            list.getInputMap().put(KeyStroke.getKeyStroke("SPACE"),"toggle");
            list.getActionMap().put("toggle",new AbstractAction(){public void actionPerformed(ActionEvent e){change(false);}});
            var p=panel(new BorderLayout(0,12));
            p.add(stack(title(title+"管理"),stats,row(hint("筛选"),query,button("刷新",this::reload),button("检测更新",()->checkResources(type)),primary("添加"+title,this::add))),BorderLayout.NORTH);
            p.add(scroll(list));p.add(row(danger("删除"+title,()->change(true)),hint("开关控制游戏能否找到文件。实际使用的"+title+"请在游戏内选择。")),BorderLayout.SOUTH);
            return p;
        }
    }
    void removeMod(){
        var mod=modList.getSelectedValue();
        if(mod==null){message("请先选中要删除的模组");return;}
        if(busy){message("请先退出游戏或等待当前操作结束");return;}
        Object[] prompt={label("将「"+mod.title()+"」移到废纸篓？",16,ink),
            hint(instanceName(mc)+"    /    "+mod.file().getFileName()),
            hint(mod.builtin()?"保留外观图片。重新导入皮肤或披风可恢复此模组。":"不会删除存档或配置。依赖此模组的其他模组可能无法启动。")};
        if(JOptionPane.showOptionDialog(frame,prompt,"删除模组",JOptionPane.YES_NO_OPTION,JOptionPane.WARNING_MESSAGE,
            null,new Object[]{"移到废纸篓","取消"},"取消")!=0)return;
        try{Management.ensureStopped(mc);mod.trash();updateLook();message("已移到废纸篓   ·   "+mod.title());}catch(Exception e){error(e);}
        refresh();
    }
    JPanel contentPage(){
        hits.setCellRenderer((l,h,i,selected,focus)->item(h.title(),h.author(),icons.get(h.icon()),selected));
        description.setText("输入项目名称或留空搜索热门项目。");description.setOpaque(false);description.setLineWrap(true);
        description.setWrapStyleWord(true);description.setEditable(false);description.setForeground(muted);
        hits.addListSelectionListener(e->{var h=hits.getSelectedValue();description.setText(h==null?"":h.desc());description.setCaretPosition(0);});
        hits.addMouseListener(new MouseAdapter(){public void mouseClicked(MouseEvent e){
            int i=hits.locationToIndex(e.getPoint());
            if(!busy&&SwingUtilities.isLeftMouseButton(e)&&e.getClickCount()==1&&i>=0&&hits.getCellBounds(i,i).contains(e.getPoint()))download();
        }});
        hits.getInputMap().put(KeyStroke.getKeyStroke("ENTER"),"details");
        hits.getActionMap().put("details",new AbstractAction(){public void actionPerformed(ActionEvent e){download();}});
        targetVersion.setPreferredSize(new Dimension(225,28));
        targetVersion.setRenderer(new DefaultListCellRenderer(){
            public Component getListCellRendererComponent(JList<?> l,Object v,int i,boolean selected,boolean focus){
                return super.getListCellRendererComponent(l,v==null?"":Loaders.display(v.toString()),i,selected,focus);
            }
        });
        targetVersion.addActionListener(e->{
            if(changing||targetVersion.getSelectedItem()==null)return;
            if(busy){changing=true;targetVersion.setSelectedItem(mc);changing=false;return;}
            if(!mc.equals(targetVersion.getSelectedItem()))switchTo((String)targetVersion.getSelectedItem(),1);
        });
        query.addActionListener(e->searchNow());kind.addActionListener(e->{
            if(!Versions.installed(mc)&&kind.getSelectedIndex()!=3){kind.setSelectedIndex(3);message("请先下载游戏版本，或直接安装整合包");return;}
            if(Loaders.type(mc).equals("vanilla")&&kind.getSelectedIndex()<2){kind.setSelectedIndex(2);message("原版只支持资源包，请先切换到带加载器的版本");return;}
            searchId++;hits.setListData(new Hit[0]);pages(0,0);updateCategory();
            if(!busy&&!changing&&currentPage==1&&downloadsPane.getSelectedIndex()==0&&query.getText().isBlank())popular();
        });
        var p=panel(new BorderLayout(0,8));
        p.add(stack(row(hint("已安装版本"),targetVersion,listing),
            row(kind,query,primary("搜索",this::searchNow),button("查找 Iris",()->{if(downloadsQueue.pending(mc)){show(12);message("请先完成或取消此实例的下载");return;}
        if(!Versions.installed(mc)){browseVersions();return;}if(Loaders.type(mc).equals("vanilla")){message("请先切换到带加载器的版本");return;}kind.setSelectedIndex(0);query.setText("Iris");searchNow();}))),BorderLayout.NORTH);
        p.add(scroll(hits));
        p.add(stack(description,row(primary("查看版本与下载",this::download),prevPage,nextPage,button("查看文件",()->{if(kind.getSelectedIndex()==3)show(10);else open(game.resolve(dirs[kind.getSelectedIndex()]));}))),BorderLayout.SOUTH);
        return p;
    }
    void filterMods(){
        String q=filter.getText().strip().toLowerCase(Locale.ROOT);
        modList.setListData(installed.stream().filter(m->(m.title()+" "+m.file().getFileName()).toLowerCase(Locale.ROOT).contains(q)).toArray(Mod[]::new));
        long active=installed.stream().filter(Mod::enabled).count();
        counts.setText(instanceName(mc)+"     /     "+(installed.isEmpty()?"尚未安装模组，可前往下载中心":"共 "+installed.size()+" 个     ·     已启用 "+active+" 个     ·     已停用 "+(installed.size()-active)+" 个"));
    }
    void refresh(){
        int job=++generation;
        new SwingWorker<List<Mod>,Void>(){
            protected List<Mod> doInBackground()throws Exception{return mods();}
            protected void done(){if(job==generation)try{installed=get();filterMods();}catch(Exception e){error(e);}}
        }.execute();
    }
    void flip(int i){
        if(i<0||i>=modList.getModel().getSize())return;
        if(busy){message("请等游戏退出或当前操作结束后再切换模组");return;}
        var mod=modList.getModel().getElementAt(i);
        try{
            Management.ensureStopped(mc);mod.toggle();message(mod.title()+(mod.enabled()?" 已停用":" 已启用")+"，下次启动生效");refresh();
        }catch(Exception e){error(e);refresh();}
    }
    JPanel manager(){
        modList.setCellRenderer((l,m,i,selected,focused)->{
            var p=item(m.title(),m.version()+"    ·    "+m.file().getFileName(),m.icon(),selected);
            var sw=hint(m.enabled()?"启用":"停用");sw.setIcon(toggle(m.enabled()));sw.setHorizontalTextPosition(SwingConstants.LEFT);sw.setIconTextGap(12);
            p.add(sw,BorderLayout.EAST);return p;
        });
        filter.getDocument().addDocumentListener(new javax.swing.event.DocumentListener(){
            public void insertUpdate(javax.swing.event.DocumentEvent e){filterMods();}
            public void removeUpdate(javax.swing.event.DocumentEvent e){filterMods();}
            public void changedUpdate(javax.swing.event.DocumentEvent e){filterMods();}
        });
        modList.addMouseListener(new MouseAdapter(){
            public void mouseClicked(MouseEvent e){
                int i=modList.locationToIndex(e.getPoint());
                if(i>=0&&SwingUtilities.isLeftMouseButton(e)&&modList.getCellBounds(i,i).contains(e.getPoint())
                    &&(e.getX()>modList.getWidth()-108?e.getClickCount()==1:e.getClickCount()==2))flip(i);
            }
        });
        modList.getInputMap().put(KeyStroke.getKeyStroke("SPACE"),"flip");
        modList.getActionMap().put("flip",new AbstractAction(){public void actionPerformed(ActionEvent e){flip(modList.getSelectedIndex());}});
        var p=panel(new BorderLayout(0,12));
        p.add(stack(title("模组管理"),counts,row(hint("筛选"),filter,button("刷新",this::refresh),button("检测全部更新",()->checkResources(0)),button("模组目录",()->open(game.resolve("mods"))),primary("添加模组",()->{downloadsPane.setSelectedIndex(0);show(1);}))),BorderLayout.NORTH);
        var remove=button("删除模组",this::removeMod);tint(remove,2);
        modList.getInputMap().put(KeyStroke.getKeyStroke("BACK_SPACE"),"removeMod");
        modList.getActionMap().put("removeMod",new AbstractAction(){public void actionPerformed(ActionEvent e){removeMod();}});
        p.add(scroll(modList));p.add(row(remove,hint("选中模组可移到废纸篓。点击右侧开关可临时停用。")),BorderLayout.SOUTH);return p;
    }
    JPanel imports(){
        var parts=new ArrayList<Component>();parts.add(title("导入文件"));
        parts.add(hint("仅导入可信来源的文件。请确认模组支持当前版本 并已安装所需依赖。"));
        for(int i=0;i<3;i++){
            int k=i;String text=new String[]{"当前加载器模组   /   JAR","光影包   /   ZIP","资源包   /   ZIP"}[i];
            parts.add(label(text,17,ink));
            parts.add(row(button("选择文件",()->{
                if(busy)return;Path f=choose(text);if(f==null)return;
                work("检查文件…",()->install(f,f.getFileName().toString(),k),dest->message("已导入 "+dest.getFileName()));
            }),button("打开文件夹",()->open(game.resolve(dirs[k])))));
        }
        parts.add(hint("在游戏内选择资源包或光影包。更换模组版本前请移走旧版。"));
        return stack(parts.toArray(Component[]::new));
    }
    final JButton stopSync=button("关闭自动同步",()->{
        if(busy)return;
        prefs.remove("linked."+mc);
        try{save();updateLook();message("自动同步已关闭，账号当前皮肤不变");}catch(Exception e){error(e);}
    });
    final JLabel syncStatus=hint(" ");
    void accountLook(boolean cape){
        if(busy)return;
        String app=client.getText().strip();
        if(!Auth.validClient(app)){show(5);message("请先在运行设置填写获准的微软应用 ID，再返回角色外观");return;}
        try{
            var skin=cape?null:OnlineLook.read(game);
            save();
            work("登录微软账号，读取正版角色…",()->Auth.login(app,frame),a->{
                if(cape)chooseCape(a);else confirmSkin(a,skin);
            });
        }catch(Exception e){error(e);}
    }
    void confirmSkin(Auth.Account a,OnlineLook.Skin skin){
        var auto=new JCheckBox("以后用此账号正版启动当前实例时，自动同步本地皮肤",true);
        Object[] text={"将当前皮肤上传至 "+a.name+" ？",Loaders.display(mc)+"   ·   "+(skin.slim()?"细胳膊模型":"经典模型"),
            "会替换此账号在所有设备和游戏版本上的公开皮肤。","开启同步后，后续导入的皮肤也会在正版启动时公开。",auto};
        if(JOptionPane.showConfirmDialog(frame,text,"同步正版皮肤",JOptionPane.OK_CANCEL_OPTION)!=JOptionPane.OK_OPTION)return;
        work("正在上传正版皮肤…",()->OnlineLook.publish(a,skin),stamp->{
            prefs.setProperty(OnlineLook.key(a,mc),stamp);
            if(auto.isSelected())prefs.setProperty("linked."+mc,a.id.toString());
            else prefs.remove("linked."+mc);
            try{save();}catch(Exception e){error(e);}
            updateLook();message("已同步至 "+a.name+"，其他玩家可能需要重新连接才能看到。");
        });
    }
    void chooseCape(Auth.Account a){
        if(a.capes.isEmpty()){
            JOptionPane.showMessageDialog(frame,a.name+" 还没有官方披风。自定义 PNG 披风只能在本机显示。");return;
        }
        var pick=new JComboBox<OnlineLook.Cape>(a.capes.toArray(OnlineLook.Cape[]::new));
        for(var c:a.capes)if(c.active())pick.setSelectedItem(c);
        Object[] text={a.name+"  ·  账号已拥有的披风",pick,"更改对所有实例生效。本机导入的 PNG 披风会遮住官方披风。"};
        int action=JOptionPane.showOptionDialog(frame,text,"正版披风",JOptionPane.DEFAULT_OPTION,JOptionPane.PLAIN_MESSAGE,
            null,new String[]{"穿戴","隐藏官方披风","取消"},"穿戴");
        if(action!=0&&action!=1)return;
        var selected=action==0?(OnlineLook.Cape)pick.getSelectedItem():null;
        work("更新官方披风…",()->OnlineLook.send(OnlineLook.cape(a,selected)),r->
            message(a.name+(selected==null?" 已隐藏官方披风":" 已穿戴 "+selected.alias())+"，重新进入服务器后查看。"));
    }
    void syncOnLaunch(Auth.Account a)throws Exception{
        if(!a.id.toString().equals(prefs.getProperty("linked."+mc)))return;
        Path dir=game.resolve("looks");
        if(!Files.exists(dir.resolve("skin.png"))||Files.exists(dir.resolve("removed"))||
            Files.exists(game.resolve("mods/mclg-local-look.jar.disabled")))return;
        try{
            var skin=OnlineLook.read(game);
            String key=OnlineLook.key(a,mc);
            if(OnlineLook.current(a,skin,prefs.getProperty(key,"")))return;
            message("同步 "+a.name+" 的正版皮肤…");
            String stamp=OnlineLook.publish(a,skin);
            prefs.setProperty(key,stamp);
            SwingUtilities.invokeAndWait(()->{try{save();}catch(Exception e){error(e);}});
        }catch(Exception ex){
            int[] answer={-1};
            SwingUtilities.invokeAndWait(()->answer[0]=JOptionPane.showConfirmDialog(frame,
                "未能确认正版皮肤同步。仍要继续启动游戏吗？\n"+ex.getMessage(),"正版皮肤",JOptionPane.YES_NO_OPTION));
            if(answer[0]!=JOptionPane.YES_OPTION)throw new IOException("已取消启动");
        }
    }
    void updateLook(){
        boolean linked=prefs.containsKey("linked."+mc);
        stopSync.setVisible(linked);
        syncStatus.setText(linked?"已开启 · 绑定账号正版启动时同步皮肤":"同步到正版账号后，其他玩家可看到账号外观。");
        readSkin();
        var dir=game.resolve("looks");
        if(Files.exists(dir.resolve("removed"))){look.setText("外观模组已删除，重新导入图片即可恢复");return;}
        if(Files.exists(game.resolve("mods/mclg-local-look.jar.disabled"))){look.setText(instanceName(mc)+"    /    请在模组管理中启用 MCLG Local Look");return;}
        look.setText(instanceName(mc)+"    /    皮肤  "+(Files.exists(dir.resolve("skin.png"))?"已导入":"默认")+"       披风  "+(Files.exists(dir.resolve("cape.png"))?"已导入":"无"));
    }
    void changeLook(boolean cape,boolean clear){
        if(busy)return;
        try{
            if(clear){Files.deleteIfExists(game.resolve(cape?"looks/cape.png":"looks/skin.png"));if(!cape){Files.deleteIfExists(game.resolve("looks/skin.name"));prefs.remove("linked."+mc);save();}}
            else{var path=choose("导入 PNG");if(path==null)return;png(path,cape);Files.deleteIfExists(game.resolve("looks/removed"));if(!cape)Glass.remember(path);}
            updateLook();message("外观已更新，下次启动生效");
            if(clear&&!cape)message("已移除本地皮肤，自动同步已关闭。正版账号皮肤保持不变。");
            if(!clear&&!cape&&mode.getSelectedIndex()==1&&!prefs.containsKey("linked."+mc)&&
                JOptionPane.showConfirmDialog(frame,"已导入当前实例。是否登录并同步到正版账号，让其他玩家看到？","联机皮肤",JOptionPane.YES_NO_OPTION)==JOptionPane.YES_OPTION)
                accountLook(false);
        }catch(Exception e){error(e);}
    }
    JPanel looks(){
        updateLook();slim.setSelected(Files.exists(game.resolve("looks/slim")));
        slim.addActionListener(e->{try{
            Path p=game.resolve("looks/slim");if(slim.isSelected())Files.writeString(p,"1");else Files.deleteIfExists(p);readSkin();
        }catch(Exception ex){error(ex);}});
        var page=panel(new BorderLayout(16,20));
        page.add(stack(title("角色外观"),look),BorderLayout.NORTH);
        var preview=card(bg,20);preview.setPreferredSize(new Dimension(215,336));
        previewTitle.setHorizontalAlignment(SwingConstants.CENTER);previewInfo.setHorizontalAlignment(SwingConstants.CENTER);
        figure.setHorizontalAlignment(SwingConstants.CENTER);
        var caption=panel(new GridLayout(2,1,0,3));caption.add(previewTitle);caption.add(previewInfo);
        preview.add(figure);preview.add(caption,BorderLayout.SOUTH);
        var holder=panel(new BorderLayout());holder.add(preview,BorderLayout.NORTH);page.add(holder,BorderLayout.WEST);
        var fields=stack(label("皮肤",18,ink),hint("64 × 64 PNG    ·    默认仅本机显示"),
            row(primary("导入皮肤",()->changeLook(false,false)),button("恢复默认",()->changeLook(false,true))),
            slim,label("披风",18,ink),hint("64 × 32 PNG    ·    自定义披风仅本机可见"),
            row(button("导入披风",()->changeLook(true,false)),button("移除披风",()->changeLook(true,true))),
            label("正版联机",18,ink),syncStatus,
            row(primary("同步正版皮肤",()->accountLook(false)),button("官方披风",()->accountLook(true)),stopSync));
        slim.setText("本地皮肤使用细胳膊模型");page.add(fields);return page;
    }
    void chooseJava(){
        Path p=choose("选择 JDK 的 bin/java、.jdk 或 .jre");if(p==null)return;
        if(Files.isDirectory(p))p=p.resolve("Contents/Home/bin/java");
        try{
            var info=new Properties();
            try(var in=Files.newInputStream(p.toRealPath().getParent().getParent().resolve("release"))){info.load(in);}
            if(!p.endsWith("bin/java")||!Files.isExecutable(p)||!info.getProperty("JAVA_VERSION","").startsWith("\"25."))
                throw new IOException("请选择 Java 25 的 bin/java");
            runtime=p.toString();javaPath.setText(runtime);save();message("已保存 Java 路径");
        }catch(Exception e){error(e);}
    }
    void updateSettings(){
        String src=JOptionPane.showInputDialog(frame,"留空时优先使用官网，连接或下载失败时自动切换到花生壳国内镜像。\n也可以指定 HTTPS 目录或本地文件夹的绝对路径。",prefs.getProperty("updateOverride",""));
        if(src==null)return;
        try{Updates.source(src.strip());prefs.setProperty("updateOverride",src.strip());save();checkUpdate(true);}
        catch(Exception e){error(e);}
    }
    JScrollPane notesPane(String notes){
        var area=new JTextArea(notes,11,36);
        area.setLineWrap(true);area.setWrapStyleWord(true);area.setEditable(false);
        area.setFont(new Font(Font.SANS_SERIF,Font.PLAIN,15));area.setForeground(ink);
        area.setBackground(bg);area.setMargin(new Insets(12,14,12,14));area.setCaretPosition(0);
        return new JScrollPane(area);
    }
    void showNotes(){
        JOptionPane.showMessageDialog(frame,notesPane(Updates.localNotes()),"MCLG 更新日志",JOptionPane.PLAIN_MESSAGE);
    }
    void startupUpdate(){
        try{
            var path=Updates.current();
            if(!Updates.VERSION.equals(prefs.getProperty("seenNotes"))&&Files.isRegularFile(path.resolveSibling(path.getFileName()+".bak"))){
                showNotes();prefs.setProperty("seenNotes",Updates.VERSION);save();
            }
        }catch(Exception e){message("暂时无法记录日志阅读状态");}
        checkUpdate(false);
    }
    void checkUpdate(boolean manual){
        String value=prefs.getProperty("updateOverride","");
        if(manual)message("正在检查 MCLG 更新…");
        new SwingWorker<Updates.Offer,Void>(){
            String notes;
            protected Updates.Offer doInBackground()throws Exception{
                var offer=Updates.checkUpdate(value);
                if(Updates.newer(offer.version()))notes=Updates.notes(offer);
                return offer;
            }
            protected void done(){
                if(!value.equals(prefs.getProperty("updateOverride","")))return;
                try{
                    var offer=get();
                    if(!Updates.newer(offer.version())){if(manual)message("当前已是最新版本 · MCLG "+Updates.VERSION);return;}
                    if(busy){message("发现 MCLG "+offer.version()+"，可在设置中更新");return;}
                    if(JOptionPane.showOptionDialog(frame,new Object[]{"发现新版 MCLG "+offer.version()+"    ·    当前版本 "+Updates.VERSION,notesPane(notes),"新版将单独保存。安装后请双击原来的启动器。"},"MCLG 更新",JOptionPane.DEFAULT_OPTION,JOptionPane.QUESTION_MESSAGE,null,new String[]{"立即更新","稍后"},"立即更新")!=0){message("已暂缓更新");return;}
                    save();
                    enqueue(DownloadQueue.Request.launcher(offer));
                }catch(Exception ex){if(manual){message("检查更新失败");JOptionPane.showMessageDialog(frame,"无法验证更新，请检查更新源及网络。\n"+ex.getMessage());}}
            }
        }.execute();
    }
    static final Color[] defaults={green,mint,new Color(0xfce9e6),green};
    static Color[] colors=defaults.clone();
    final Landscape thumb=new Landscape();
    static void tint(JButton b,int role){
        b.putClientProperty("role",role);var color=colors[role];b.setBackground(color);
        double luminance=0;
        int[] rgb={color.getRed(),color.getGreen(),color.getBlue()};
        for(int i=0;i<3;i++){double c=rgb[i]/255.;luminance+=new double[]{.2126,.7152,.0722}[i]*(c<.04045?c/12.92:Math.pow((c+.055)/1.055,2.4));}
        b.setForeground(role==2&&color.equals(defaults[2])?new Color(0xa33535):luminance>.38?ink:luminance>.18?Color.BLACK:white);
    }
    void recolor(Container parent){
        for(Component c:parent.getComponents()){
            if(c instanceof JButton b&&b.getClientProperty("role") instanceof Integer role)tint(b,role);
            if(c instanceof Container child)recolor(child);
        }
    }
    void updateTheme(){
        recolor(frame.getContentPane());rail.accent=colors[3];
        if(rail.active!=null)rail.active.setForeground(colors[3]);
        for(int i=0;i<4;i++)prefs.setProperty("color"+i,Integer.toString(colors[i].getRGB()));
        frame.repaint();
        try{save();message("个性化设置已保存");}catch(Exception e){error(e);}
    }
    void setPicture(java.awt.image.BufferedImage picture){
        backdrop.picture=picture;thumb.picture=picture;thumb.repaint();backdrop.repaint();
    }
    static java.awt.image.BufferedImage picture(Path path)throws IOException{
        try(var in=javax.imageio.ImageIO.createImageInputStream(path.toFile())){
            if(in==null)throw new IOException("无法读取图片");
            var readers=javax.imageio.ImageIO.getImageReaders(in);
            if(!readers.hasNext())throw new IOException("请选择 PNG 或 JPEG 图片");
            var r=readers.next();
            try{
                r.setInput(in);int w=r.getWidth(0),h=r.getHeight(0);
                if((long)w*h>80000000)throw new IOException("图片超过 8000 万像素");
                int factor=Math.max(1,(Math.max(w,h)+4095)/4096);
                var param=r.getDefaultReadParam();param.setSourceSubsampling(factor,factor,0,0);
                return r.read(0,param);
            }finally{r.dispose();}
        }
    }
    final Path wallpaper=home.resolve("background.png");
    void choosePicture(){
        if(busy)return;
        Path src=choose("选择首页背景 · PNG / JPEG");if(src==null)return;
        work("读取背景图片…",()->{
            var img=picture(src);
            var tmp=Files.createTempFile(home,"wall",".png");
            try{
                if(!javax.imageio.ImageIO.write(img,"png",tmp.toFile()))throw new IOException("无法保存背景");
                Files.move(tmp,wallpaper,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            }finally{Files.deleteIfExists(tmp);}
            return img;
        },img->{setPicture(img);message("已应用首页背景");});
    }
    boolean introSound(){return Boolean.parseBoolean(prefs.getProperty("introSound","true"));}
    JCheckBox introSetting(String key,String text){
        var toggle=new JCheckBox(text,Boolean.parseBoolean(prefs.getProperty(key,"true")));
        toggle.setOpaque(false);toggle.setForeground(ink);
        toggle.addActionListener(e->{
            prefs.setProperty(key,Boolean.toString(toggle.isSelected()));
            try{save();}catch(IOException failure){error(failure);}
        });
        return toggle;
    }
    JPanel personalize(){
        thumb.setPreferredSize(new Dimension(290,170));
        var cover=panel(new FlowLayout(FlowLayout.LEFT,0,0));cover.add(thumb);
        var side=stack(label("启动游戏背景",17,ink),hint("整张替换默认背景，居中铺满首页。"),
            row(primary("选择图片",this::choosePicture),button("默认背景",()->{
                if(busy)return;
                try{Files.deleteIfExists(wallpaper);setPicture(null);message("已恢复默认背景");}catch(Exception ex){error(ex);}
            })));
        var top=panel(new BorderLayout(22,0));top.add(cover,BorderLayout.WEST);top.add(side);
        String[] titles={"主要按钮","普通按钮","删除按钮","菜单高亮"};
        var swatches=row();
        for(int i=0;i<4;i++){
            int index=i;
            var item=button(titles[i],()->{
                var next=JColorChooser.showDialog(frame,titles[index],colors[index]);
                if(next!=null){colors[index]=new Color(next.getRGB());updateTheme();}
            });
            tint(item,i);swatches.add(item);
        }
        return stack(title("启动器个性化"),top,row(introSetting("intro","打开启动器时播放开场动画"),
            introSetting("introSound","开场动画音效"),button("预览动画",()->new Intro(frame,introSound(),()->{}).play())),
            label("按钮颜色",17,ink),
            hint("点击下方按钮选择颜色，修改后自动保存。"),swatches,row(button("恢复默认配色",()->{colors=defaults.clone();updateTheme();}),primary("查看首页",()->show(0))));
    }
    JPanel settings(){
        javaPath.setText(runtime);
        return stack(title("运行设置"),row(hint("微软应用 ID"),client),hint("正版联机需获准访问 Minecraft 服务的应用 ID，账号授权在微软页面完成。"),label("默认 Java 25（旧版优先匹配已安装的 Java）    /    "+System.getProperty("os.arch"),17,ink),javaPath,
            row(button("选择 Java",this::chooseJava),button("恢复默认",()->{runtime=defaultJava();javaPath.setText(runtime);})),
            row(hint("最大内存"),memory,hint("GB"),primary("保存设置",()->{try{if(!client.getText().isBlank()&&!Auth.validClient(client.getText().strip()))throw new IOException("请填写 UUID 格式的公开应用 ID");save();message("已保存设置");}catch(Exception e){error(e);}})),
            folderTitle,directoryLabel,
            row(button("检查更新",()->checkUpdate(true)),button("更新日志",this::showNotes),button("更新源",this::updateSettings),button("打开目录",()->open(root)),button("查看启动日志",()->{try{Desktop.getDesktop().open(root.resolve("launch.log").toFile());}catch(Exception e){message("尚无启动日志");}})),
            hint("MCLG 为独立第三方启动器，与 Mojang 和 Microsoft 无隶属关系。"));
    }
    static final String AUTHOR="timmycheung1117@gmail.com";
    JPanel supportPage(){
        var page=panel(new BorderLayout(24,10));
        var preview=new JPanel(){
            Image image;
            void choose(String file,String name){
                var resource=MCLG.class.getResource("/"+file+".jpg");
                if(resource==null)return;
                image=new ImageIcon(resource).getImage();
                getAccessibleContext().setAccessibleName(name+"收款码");
                repaint();
            }
            protected void paintComponent(Graphics graphics){
                super.paintComponent(graphics);
                var g=(Graphics2D)graphics.create();
                int w=getWidth(),h=getHeight();
                g.setColor(new Color(242,246,253));g.fillRoundRect(0,0,w,h,20,20);
                if(image==null){
                    var logo=Landscape.logo();
                    g.drawImage(logo,(w-86)/2,h/2-67,86,86,null);
                    String tip="请选择左侧的支持方式";
                    g.setFont(new Font("SansSerif",0,14));g.setColor(muted);
                    g.drawString(tip,(w-g.getFontMetrics().stringWidth(tip))/2,h/2+54);
                }else{
                    double scale=Math.min((w-24.0)/image.getWidth(null),(h-24.0)/image.getHeight(null));
                    int iw=(int)(image.getWidth(null)*scale),ih=(int)(image.getHeight(null)*scale);
                    g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BICUBIC);
                    g.drawImage(image,(w-iw)/2,(h-ih)/2,iw,ih,null);
                }
                g.dispose();
            }
        };
        preview.setOpaque(false);
        var alipay=primary("支付宝",()->preview.choose("alipay","支付宝"));
        var wechat=primary("微信",()->preview.choose("wechat","微信"));
        alipay.putClientProperty("role",null);wechat.putClientProperty("role",null);
        alipay.setBackground(new Color(13,103,214));wechat.setBackground(new Color(0,128,76));
        alipay.setForeground(white);wechat.setForeground(white);
        var buttons=panel(new GridLayout(1,2,12,0));buttons.add(alipay);buttons.add(wechat);
        var copy=button("复制邮箱",()->{
            Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new java.awt.datatransfer.StringSelection(AUTHOR),null);
            message("已复制作者邮箱");
        });
        var left=stack(title("支持作者"),hint("感谢你使用 MCLG！"),hint("支持完全自愿，所有功能都可以免费使用。"),
            Box.createVerticalStrut(6),label("选择支持方式",16,ink),buttons,hint("请用对应的应用扫码并核对收款人。"),
            Box.createVerticalStrut(16),label("联系作者",16,ink),label(AUTHOR,14,ink),copy);
        left.setPreferredSize(new Dimension(286,480));
        page.add(left,BorderLayout.WEST);page.add(preview);return page;
    }
    void init()throws Exception{
        Files.createDirectories(game.resolve("looks"));
        if(Files.exists(config))try(var in=Files.newInputStream(config)){prefs.load(in);}
        DownloadSources.preference=switch(prefs.getProperty("downloadPriority","0")){case "1"->1;case "2"->2;default->0;};
        for(int j=0;j<4;j++)try{colors[j]=new Color(Integer.parseInt(prefs.getProperty("color"+j)));}catch(Exception ignored){}
        rail.accent=colors[3];
        if(Files.isRegularFile(wallpaper))try{setPicture(picture(wallpaper));}catch(Exception ignored){}
        String selected=prefs.getProperty("version","26.1");
        try{Versions.select(Versions.installed(selected)?selected:Versions.local().stream().findFirst().orElse("26.1"));}
        catch(Exception e){Versions.select("26.1");message("上次版本不可用，请在版本管理中检查");}
        String savedJava=prefs.getProperty("java","");
        if(!savedJava.isBlank()&&Files.isExecutable(Path.of(savedJava)))runtime=savedJava;
        name.setText(prefs.getProperty("name","Player"));
        memory.setSelectedItem(Integer.valueOf(prefs.getProperty("ram","4")));client.setText(prefs.getProperty("client",""));mode.setSelectedIndex(Boolean.parseBoolean(prefs.getProperty("online"))?1:0);
        var logo=Landscape.logo();if(Taskbar.isTaskbarSupported()&&Taskbar.getTaskbar().isSupported(Taskbar.Feature.ICON_IMAGE))Taskbar.getTaskbar().setIconImage(logo);
        var nav=rail;nav.setBorder(new EmptyBorder(17,12,12,12));nav.setPreferredSize(new Dimension(194,0));
        var links=panel(null);links.setLayout(new BoxLayout(links,BoxLayout.Y_AXIS));
        var brand=row(new JLabel(new ImageIcon(logo.getScaledInstance(38,38,Image.SCALE_SMOOTH))),label("MCLG",21,ink));
        brand.setMaximumSize(new Dimension(200,52));brand.setAlignmentX(.5f);links.add(brand);
        for(int i:new int[]{0,1,12,6,2,7,8,10,3,4,9,5,11}){
            if(i==0||i==2||i==4){
                var group=hint(i==0?"游戏":i==2?"内容管理":"个人设置");
                group.setBorder(new EmptyBorder(6,17,3,0));group.setAlignmentX(.5f);
                group.setMaximumSize(new Dimension(200,40));links.add(group);
            }
            int index=i;var b=Glass.link(headings[i],glyph(i<6?i:i+2),()->show(index));
            b.setMinimumSize(new Dimension(150,28));b.setPreferredSize(new Dimension(170,32));b.setMaximumSize(new Dimension(200,32));b.setAlignmentX(.5f);
            while(tabs.size()<=i)tabs.add(null);tabs.set(i,b);links.add(b);links.add(Box.createVerticalStrut(1));
        }
        nav.add(links);nav.add(row(hint("MCLG  "+Updates.VERSION+"  ·  macOS")),BorderLayout.SOUTH);
        deck.setBackground(bg);deck.add(home(),"0");
        int i=1;for(var p:List.of(downloads(),manager(),imports(),looks(),settings(),localPage(),shaders.page(),resources.page(),personalize(),modpackPage(),supportPage(),managerPage)){
            var page=panel(new BorderLayout());page.setBorder(new EmptyBorder(18,20,14,20));
            var body=card(white,18);body.add(p);page.add(body);deck.add(page,""+i++);
        }
        syncVersion();show(0);
        var footer=new JPanel(new BorderLayout(12,0));footer.setBackground(white);footer.setBorder(new EmptyBorder(9,19,10,20));
        progress.setVisible(false);progress.setPreferredSize(new Dimension(93,12));footer.add(status);
        var activity=panel(new BorderLayout(12,0));activity.add(rate);var control=panel(new BorderLayout(10,0));control.add(progress);
        pauseDownload.setVisible(false);pauseDownload.setBorder(new EmptyBorder(5,12,5,12));
        pauseDownload.setToolTipText("暂停本次任务中的所有下载");
        control.add(pauseDownload,BorderLayout.EAST);activity.add(control,BorderLayout.EAST);
        footer.add(activity,BorderLayout.EAST);
        frame.getContentPane().setBackground(bg);frame.add(nav,BorderLayout.WEST);
        var main=panel(new BorderLayout());main.add(deck);main.add(footer,BorderLayout.SOUTH);frame.add(main);
        frame.addWindowFocusListener(new WindowAdapter(){public void windowGainedFocus(WindowEvent e){
            if(currentPage==0||currentPage==4){updateLook();slim.setSelected(Files.exists(game.resolve("looks/slim")));}
        }});
        recolor(frame.getContentPane());
        frame.setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);
        frame.addWindowListener(new WindowAdapter(){
            public void windowClosing(WindowEvent e){closeApp();}
            public void windowClosed(WindowEvent e){taskTimer.stop();downloadsQueue.close();}
        });
        if(Desktop.isDesktopSupported()&&Desktop.getDesktop().isSupported(Desktop.Action.APP_QUIT_HANDLER))
            Desktop.getDesktop().setQuitHandler((e,response)->{response.cancelQuit();SwingUtilities.invokeLater(this::closeApp);});
        Engine.desktop=true;
        try{downloadsQueue.restore();}catch(IOException failure){message(failure.getMessage());}
        taskTimer.start();
        frame.setMinimumSize(new Dimension(940,660));frame.setSize(1060,710);frame.setLocationRelativeTo(null);
        if(Boolean.parseBoolean(prefs.getProperty("intro","true"))){
            var intro=new Intro(frame,introSound(),this::startupUpdate);
            intro.play();frame.setVisible(true);intro.requestFocusInWindow();
        }else{frame.setVisible(true);SwingUtilities.invokeLater(this::startupUpdate);}
    }
    public static void main(String[] args){
        if(Updates.startInstalled(args))return;
        System.setProperty("apple.awt.application.name","MCLG");
        SwingUtilities.invokeLater(()->{try{new MCLG().init();}catch(Throwable e){e.printStackTrace();JOptionPane.showMessageDialog(null,e.toString());}});
    }
}
