import javax.swing.*;
import javax.swing.border.*;
import java.awt.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import java.nio.file.*;
import javax.imageio.ImageIO;
import java.util.HexFormat;
import java.security.MessageDigest;

final class Glass extends Style {
    static class Rail extends JPanel {
        Color accent=green;
        JButton active;
        double from,position;
        long start;
        final Timer animation=new Timer(15,e->repaint());
        Rail(){super(new BorderLayout());setOpaque(false);}
        int target(){return SwingUtilities.convertPoint(active,0,0,this).y;}
        void select(JButton next){
            if(next==active)return;
            boolean slide=active!=null&&isShowing();
            active=next;from=position;start=System.nanoTime();
            if(slide)animation.start();
            repaint();
        }
        protected void paintComponent(Graphics graphics){
            var g=(Graphics2D)graphics.create();smooth(g);
            int w=getWidth(),h=getHeight();
            g.setPaint(new GradientPaint(0,0,new Color(0xf1f7ff),w,h,new Color(0xe2ecfb)));
            g.fillRect(0,0,w,h);
            g.setPaint(new RadialGradientPaint(0,h*.67f,200,new float[]{0,1},new Color[]{new Color(172,221,246,90),new Color(210,239,255,0)}));
            g.fillRect(0,0,w,h);
            g.setColor(new Color(255,255,255,170));g.drawLine(w-1,0,w-1,h);
            if(active!=null){
                int to=target();
                double t=animation.isRunning()?Math.min(1,(System.nanoTime()-start)/340000000.0):1;
                double u=1-t;
                position=to+(from-to)*u*u*(1-2.4*t);
                if(t>=1)animation.stop();
                double stretch=Math.sin(t*Math.PI)*Math.min(17,Math.abs(to-from)*.11);
                double y=position-stretch/2,hh=active.getHeight()+stretch;
                int x=12;
                var shape=new RoundRectangle2D.Double(x,y,w-2*x,hh,24,24);
                for(int j=5;j>0;j--){
                    g.setColor(new Color(32,85,156,5));g.fill(new RoundRectangle2D.Double(x-j*.4,y+2,w-2*x+j*.8,hh+j,26,26));
                }
                g.setPaint(new GradientPaint(x,(float)y,new Color(255,255,255,249),w,(float)(y+hh),new Color(accent.getRed(),accent.getGreen(),accent.getBlue(),55)));
                g.fill(shape);g.setColor(new Color(255,255,255,232));g.draw(shape);
                g.setColor(accent);g.fillRoundRect(x+4,(int)(position+active.getHeight()/2)-8,3,16,3,3);
            }
            g.dispose();
        }
    }
    static JButton link(String text,Icon icon,Runnable action){
        var b=new JButton(text,icon){
            protected void paintComponent(Graphics graphics){
                if(getModel().isRollover()||isFocusOwner()){
                    var g=(Graphics2D)graphics.create();smooth(g);
                    g.setColor(new Color(255,255,255,100));g.fillRoundRect(0,0,getWidth(),getHeight(),22,22);g.dispose();
                }
                super.paintComponent(graphics);
            }
        };
        b.setUI(new javax.swing.plaf.basic.BasicButtonUI());b.setOpaque(false);b.setContentAreaFilled(false);
        b.setFocusPainted(false);b.setHorizontalAlignment(SwingConstants.LEFT);b.setRolloverEnabled(true);
        b.setFont(new Font("SansSerif",Font.PLAIN,15));b.setIconTextGap(14);
        b.setBorder(new EmptyBorder(7,16,7,6));b.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        b.addActionListener(e->action.run());return b;
    }
    static JPanel pane(int pad){
        var p=new JPanel(new BorderLayout()){
            protected void paintComponent(Graphics graphics){
                var g=(Graphics2D)graphics.create();smooth(g);
                int w=getWidth()-2,h=getHeight()-4;
                g.setColor(new Color(14,28,57,42));g.fillRoundRect(1,4,w,h,30,30);
                g.setPaint(new GradientPaint(0,0,new Color(252,254,255,247),0,h,new Color(231,239,252,237)));
                g.fillRoundRect(1,1,w,h,30,30);g.setColor(new Color(255,255,255,220));g.drawRoundRect(1,1,w,h,30,30);g.dispose();
            }
        };p.setOpaque(false);p.setBorder(new EmptyBorder(pad+1,pad+6,pad+4,pad+6));return p;
    }
    static void combo(JComboBox<String> c){
        c.setFont(new Font("SansSerif",Font.PLAIN,15));c.setForeground(ink);c.setOpaque(false);
        c.setUI(new javax.swing.plaf.basic.BasicComboBoxUI(){
            protected JButton createArrowButton(){
                var button=new JButton(){
                    protected void paintComponent(Graphics gr){
                        var g=(Graphics2D)gr.create();smooth(g);g.translate(getWidth()/2,getHeight()/2);
                        g.setColor(muted);g.setStroke(new BasicStroke(1.6f));g.drawPolyline(new int[]{-4,0,4},new int[]{-2,2,-2},3);g.dispose();
                    }
                };
                button.setContentAreaFilled(false);button.setBorder(null);return button;
            }
            public void paintCurrentValueBackground(Graphics g,Rectangle b,boolean focus){}
        });
        c.setRenderer(new DefaultListCellRenderer(){
            public Component getListCellRendererComponent(JList<?> l,Object v,int i,boolean s,boolean f){
                super.getListCellRendererComponent(l,v,i,s,f);setOpaque(i>=0);
                if(i<0)setForeground(ink);setBorder(new EmptyBorder(3,0,3,5));return this;
            }
        });
        c.setBorder(null);
    }
    record Skin(String title,String info,Icon face,Icon body){}
    static String fingerprint(Path file)throws Exception{
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file)));
    }
    static void remember(Path file)throws Exception{
        Path dir=game.resolve("looks");
        Files.writeString(dir.resolve("skin.name"),fingerprint(dir.resolve("skin.png"))+"\n"+file.getFileName().toString().replaceFirst("(?i)[.]png$",""));
    }
    static Skin inspect(Path game,boolean online){
        Path dir=game.resolve("looks"),file=dir.resolve("skin.png");
        String fallback=online?"账号皮肤":"游戏默认";
        if(Files.exists(dir.resolve("removed"))||Files.exists(game.resolve("mods/mclg-local-look.jar.disabled")))
            return new Skin(fallback,"本地外观已停用",glyph(4),null);
        if(!Files.exists(file))return new Skin(fallback,online?"登录后由游戏加载":"未导入本地皮肤",glyph(4),null);
        try{
            if(Files.size(file)>4194304)throw new java.io.IOException();
            BufferedImage image;
            try(var input=ImageIO.createImageInputStream(file.toFile())){
                var reader=ImageIO.getImageReadersByFormatName("PNG").next();
                try{
                    reader.setInput(input);
                    if(reader.getWidth(0)!=64||reader.getHeight(0)!=64)throw new java.io.IOException();
                    image=reader.read(0);
                }finally{reader.dispose();}
            }
            String title="自定义皮肤";
            try{
                var lines=Files.readAllLines(dir.resolve("skin.name"));
                if(lines.size()==2&&!lines.get(1).isBlank()&&lines.get(0).equals(fingerprint(file)))title=lines.get(1);
            }catch(Exception ignored){}
            boolean slim=Files.exists(dir.resolve("slim"));
            return render(image,title,slim,slim?"细胳膊模型":"经典模型");
        }catch(Exception ex){return new Skin("皮肤读取失败","请重新导入 PNG",glyph(4),null);}
    }
    static Skin render(BufferedImage image,String title,boolean slim,String info){
            var head=new BufferedImage(40,40,2);var g=head.createGraphics();
            g.drawImage(image,0,0,40,40,8,8,16,16,null);g.drawImage(image,0,0,40,40,40,8,48,16,null);g.dispose();
            var figure=new BufferedImage(112,224,2);g=figure.createGraphics();g.scale(7,7);
            int w=slim?3:4;
            for(int[] part:new int[][]{{4,0,8,8,8,8,40,8},{4,8,8,12,20,20,20,36},{4-w,8,w,12,44,20,44,36},{12,8,w,12,36,52,52,52},{4,20,4,12,4,20,4,36},{8,20,4,12,20,52,4,52}})
                for(int i:new int[]{4,6})g.drawImage(image,part[0],part[1],part[0]+part[2],part[1]+part[3],part[i],part[i+1],part[i]+part[2],part[i+1]+part[3],null);
            g.dispose();
            return new Skin(title,info,new ImageIcon(head),new ImageIcon(figure));
    }
    static final String[] names={"Alex","Ari","Efe","Kai","Makena","Noor","Steve","Sunny","Zuri"};
    static final java.util.Map<String,Skin> defaults=new java.util.concurrent.ConcurrentHashMap<>();
    static Skin defaultSkin(String player,Versions.Profile version,String reason){
        if(!player.matches("[A-Za-z0-9_]{3,16}"))return new Skin("默认皮肤","请输入有效昵称",glyph(4),null);
        if(version==null)return new Skin("游戏默认",reason,glyph(4),null);
        Path jar=cache.resolve(version.client());
        int hash=java.util.UUID.nameUUIDFromBytes(("OfflinePlayer:"+player).getBytes(java.nio.charset.StandardCharsets.UTF_8)).hashCode();
        String key=version.id()+":"+Math.floorMod(hash,18);
        Skin found=defaults.get(key);
        if(found==null)try(var z=new java.util.zip.ZipFile(jar.toFile())){
            String dir="assets/minecraft/textures/entity/";
            boolean modern=z.getEntry(dir+"player/slim/ari.png")!=null;
            int n=Math.floorMod(hash,18);
            boolean slim=modern?n<9:(hash&1)==1;
            String title=modern?names[n%9]:(slim?"Alex":"Steve");
            String path=dir+(modern?"player/"+(slim?"slim/":"wide/"):"")+title.toLowerCase(java.util.Locale.ROOT)+".png";
            var entry=z.getEntry(path);
            if(entry!=null)try(var in=z.getInputStream(entry)){
                var image=ImageIO.read(in);
                if(image!=null&&image.getWidth()==64&&image.getHeight()==64){
                    found=render(image,title,slim,"默认 · "+(slim?"细胳膊":"经典模型"));
                    defaults.put(key,found);
                }
            }
        }catch(Exception ignored){}
        if(found==null)return new Skin("游戏默认",reason,glyph(4),null);
        if(reason.contains("停用"))return new Skin(found.title(),reason,found.face(),found.body());
        return found;
    }
    static BufferedImage onlineImage(String url)throws Exception{
        var uri=java.net.URI.create(url);
        if(!"textures.minecraft.net".equals(uri.getHost())||!uri.getPath().matches("/texture/[a-f0-9]{32,64}"))return null;
        try(var in=get("https://textures.minecraft.net"+uri.getPath()).body()){
            var image=ImageIO.read(new java.io.ByteArrayInputStream(in.readNBytes(1048576)));
            return image!=null&&image.getWidth()==64&&image.getHeight()==64?image:null;
        }
    }
}
