import java.awt.*;
import java.awt.event.*;
import java.util.Random;
import java.awt.font.FontRenderContext;
import java.awt.geom.*;
import java.awt.image.BufferedImage;

import javax.swing.*;

// A fixed timeline makes the landing and explosion independent of the display refresh rate.
final class Intro extends JPanel implements KeyEventDispatcher {
    static final double END=2.70;
    static final double LAND=.46,DROP=.58,CONTACT=1.02,BREAK=1.38;
    private final Timer timer=new Timer(16,e->tick());
    private final JFrame frame;
    private final Runnable done;
    private long start;
    private boolean finished;
    Intro(JFrame frame,Runnable done){
        this.frame=frame;this.done=done;
        setOpaque(true);
        setFocusable(true);
        addMouseListener(new MouseAdapter(){public void mousePressed(MouseEvent e){finish();}});
    }
    void play(){
        frame.setGlassPane(this);
        setVisible(true);
        KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher(this);
        start=0;timer.start();
    }
    public boolean dispatchKeyEvent(KeyEvent e){
        if(!frame.isActive())return false;
        if(e.getID()==KeyEvent.KEY_PRESSED)finish();
        e.consume();return true;
    }
    private double seconds(){return start==0?0:(System.nanoTime()-start)/1e9;}
    private void tick(){if(seconds()>=END)finish();else repaint();}
    private void finish(){
        if(finished)return;
        finished=true;timer.stop();
        KeyboardFocusManager.getCurrentKeyboardFocusManager().removeKeyEventDispatcher(this);
        setVisible(false);
        SwingUtilities.invokeLater(done);
    }
    protected void paintComponent(Graphics g){
        if(start==0)start=System.nanoTime();
        draw((Graphics2D)g,getWidth(),getHeight(),seconds());
    }
    private static double unit(double t){return Math.max(0,Math.min(1,t));}
    private static double ease(double t){t=unit(t);return t*t*(3-2*t);}
    private record Block(double width,BufferedImage print){}
    private static final Block[] letters=new Block[11];
    private static final double[] first=new double[11],last=new double[11];
    private static final int[] mark={0,4,9,10};
    static{
        var type=new Font("HelveticaNeue-CondensedBlack",Font.PLAIN,160);
        if(type.getFamily().equals("Dialog"))type=new Font("SansSerif",Font.BOLD,160);
        var context=new FontRenderContext(null,true,true);
        for(int i=0;i<letters.length;i++){
            var shape=type.createGlyphVector(context,"MINECRAFTLG".substring(i,i+1)).getOutline();
            var box=shape.getBounds2D();
            var matrix=AffineTransform.getScaleInstance(109/box.getHeight(),100/box.getHeight());
            matrix.translate(-box.getCenterX(),-box.getMaxY());
            Shape face=matrix.createTransformedShape(shape);
            letters[i]=new Block(face.getBounds2D().getWidth(),print(face,i>=9));
        }
        arrange(first,new int[]{0,1,2,3,4,5,6,7,8},1,10);
        arrange(last,mark,1.36,11);
    }
    private static void arrange(double[] positions,int[] ids,double scale,double gap){
        double width=-gap;
        for(int id:ids)width+=letters[id].width*scale+gap;
        double x=-width/2;
        for(int id:ids){
            double w=letters[id].width*scale;
            positions[id]=x+w/2;
            x+=w+gap;
        }
    }
    // Render the bevel at Retina resolution once, then move the rigid type as a single piece.
    private static BufferedImage print(Shape face,boolean blue){
        var img=new BufferedImage(480,360,BufferedImage.TYPE_INT_ARGB_PRE);
        var a=img.createGraphics();
        Style.smooth(a);a.scale(3,3);a.translate(80,106);
        a.setPaint(new GradientPaint(0,-100,new Color(blue?0x193d9e:0x15181c),0,0,new Color(blue?0x0f2469:0x020406)));
        for(int d=16;d>=1;d--){
            a.translate(d*.29,d*.34);a.fill(face);a.translate(-d*.29,-d*.34);
        }
        a.setPaint(new GradientPaint(-32,-100,new Color(blue?0x4584fa:0x34393f),28,0,new Color(blue?0x1752d9:0x131619)));
        a.fill(face);
        a.setStroke(new BasicStroke(.85f));
        a.setColor(new Color(255,255,255,65));a.draw(face);
        a.dispose();return img;
    }
    private static void shadow(Graphics2D g,double x,double height,double width){
        var a=(Graphics2D)g.create();
        double h=Math.max(0,height);
        a.translate(x+6+h*.16,1);a.scale(width*.9+h*.22,7+h*.07);
        a.setPaint(new RadialGradientPaint(0,0,1,new float[]{0,1},
            new Color[]{new Color(20,25,32,(int)(85/(1+h*.035))),new Color(20,25,32,0)}));
        a.fillRect(-1,-1,2,2);
        if(h<10){
            a.scale(.78,.36);
            a.fillRect(-1,-1,2,2);
        }
        a.dispose();
    }
    private static void letter(Graphics2D g,int i,double x,double height,double scale,double tilt){
        var a=(Graphics2D)g.create();
        a.translate(x,-height-5*scale);a.rotate(tilt);a.scale(scale/3,scale/3);
        a.drawImage(letters[i].print,-240,-318,null);
        a.dispose();
    }
    private static void rect(Graphics2D g,int rgb,int x,int y,int w,int h){
        g.setColor(new Color(rgb));g.fillRect(x,y,w,h);
    }
    // Draw three planes in local pixel coordinates so the fuse moves with the box.
    private static void charge(Graphics2D base,double t,double altitude){
        var g=(Graphics2D)base.create();
        double f=unit((t-DROP)/(CONTACT-DROP)),pulse=ease((t-BREAK+.13)/.13);
        g.translate(0,-105-altitude);
        g.rotate(-.28*(1-f));
        g.scale(4+.53*pulse,4+.53*pulse);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_OFF);
        g.translate(-12,-19);
        var side=(Graphics2D)g.create();
        side.translate(19,0);side.shear(0,-.5);
        rect(side,0x651c22,0,0,6,19);
        for(int x=0;x<6;x+=2)rect(side,0xad2922,x,1,1,17);
        rect(side,0xbdae9e,0,6,6,7);
        rect(side,0x71392d,2,8,2,3);side.dispose();
        var lid=(Graphics2D)g.create();
        lid.shear(-2,0);rect(lid,0xff8851,0,-3,19,3);
        for(int x=1;x<19;x+=4)rect(lid,0xda4128,x,-3,2,3);
        lid.dispose();
        rect(g,0x832024,0,0,19,19);
        for(int x=1;x<19;x+=3){
            rect(g,0xe53828,x,0,2,18);
            rect(g,0xff6942,x,1,1,15);
            rect(g,0xff9c62,x,0,2,1);
        }
        rect(g,0x8e1c19,0,5,19,9);
        rect(g,0xfff4d7,0,6,19,7);
        String[] type={"11111010001011111","00100011001000100","00100010101000100","00100010011000100","00100010001000100"};
        for(int y=0;y<5;y++)for(int x=0;x<17;x++)if(type[y].charAt(x)=='1')rect(g,0x211d26,x+1,y+7,1,1);
        rect(g,0x493539,10,-3,5,2);rect(g,0x2d3039,12,-6,1,4);
        rect(g,0x2d3039,13,-7,3,2);
        int spark=15+(int)(t*20)%2;
        rect(g,0xff8327,spark,-9,3,3);rect(g,0xfff699,spark,-9,2,2);
        for(int i=0;i<5;i++){
            double a=i*1.25+t*6;
            rect(g,0xffae32,16+(int)(4*Math.cos(a)),-8+(int)(4*Math.sin(a)),1,1);
        }
        if(t>=CONTACT){
            g.setColor(new Color(255,255,240,(int)(pulse*200+44*(.5+.5*Math.cos(37*t)))));
            g.fillPolygon(new int[]{0,6,25,25,19,0},new int[]{0,-3,-3,16,19,19},6);
        }
        g.dispose();
    }
    // Stepped silhouettes, shaded undersides and bright rims. Cache the sprites once.
    private static BufferedImage puff(int shade){
        var img=new BufferedImage(24,24,BufferedImage.TYPE_INT_ARGB);
        for(int y=0;y<24;y++)for(int x=0;x<24;x++){
            double r=Math.hypot(x-11.5,y-11.5);
            if(r>11.6)continue;
            int value=Math.min(255,shade+(r>10.4?15:y<6?26:y>16?-28:0));
            img.setRGB(x,y,new Color(value,value,Math.min(255,value+5)).getRGB());
        }
        return img;
    }
    private static final BufferedImage[] smoke={puff(110),puff(157),puff(202),puff(243)};
    private static void explosion(Graphics2D base,double t){
        if(t<0||t>1)return;
        var g=(Graphics2D)base.create();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
        var rng=new Random(581);
        // Debris follows ballistic arcs from the impact and stops at the floor.
        for(int i=0;i<90;i++){
            double vx=rng.nextGaussian()*650,vy=-rng.nextDouble()*720;
            int x=(int)(vx*t),y=(int)(-98+vy*t+970*t*t);
            int d=(int)((6+rng.nextInt(13))*(1-ease((t-.22)/.44)));
            if(y<0)rect(g,i%3==0?0xe74922:i%3==1?0x30394b:0xffaf41,x,y,d,d);
        }
        for(int i=0;i<42;i++){
            double angle=i*2.4,radius=110+rng.nextDouble()*225;
            double age=t-rng.nextDouble()*.09,life=.48+rng.nextDouble()*.38;
            int size=112+rng.nextInt(121);
            if(age<0||age>life)continue;
            double travel=1-Math.exp(-8*age),fade=ease((age/life-.38)/.62);
            int d=(int)(size*(.36+.64*ease(age/.14))*(1-.68*fade));
            int x=(int)(Math.cos(angle)*radius*travel),y=(int)(-90+Math.sin(angle)*radius*.46*travel-96*age);
            g.setComposite(AlphaComposite.SrcOver.derive((float)(1-fade)));
            g.drawImage(smoke[i/11],x-d/2,Math.min(-d/2+8,y-d/2),d,d,null);
        }
        if(t<.24){
            int d=(int)(140+330*ease(t/.23));
            g.setComposite(AlphaComposite.SrcOver.derive((float)(1-ease(t/.24))));
            g.drawImage(smoke[3],-d/2,-105-d/2,d,d,null);
            rect(g,0xffeca7,-d/4,-105-d/4,d/2,d/2);
            rect(g,0xfffce5,-d/3,-125,2*d/3,40);
        }
        g.dispose();
    }
    static void draw(Graphics2D graphics,int w,int h,double t){
        var g=(Graphics2D)graphics.create();
        Style.smooth(g);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.setPaint(new LinearGradientPaint(0,0,0,h,new float[]{0,.56f,1},
            new Color[]{new Color(0xd4e7fa),new Color(0xf9fcff),new Color(0xeeeeeb)}));
        g.fillRect(0,0,w,h);
        double scale=Math.min(w/960.,h/600.);
        g.translate(w/2.,h*.5+scale*59);g.scale(scale,scale);
        g.setPaint(new GradientPaint(0,0,new Color(0xd6dfe8),0,135,new Color(0xf1f4f6)));
        g.fill(new Rectangle2D.Double(-w/scale,0,2*w/scale,h/scale));
        g.setColor(new Color(255,255,255,120));
        for(int x=-1400;x<=1400;x+=84)g.drawLine(x,0,x*3,360);
        for(int y=12;y<h/scale;y+=12+y/2)g.drawLine(-w,y,w,y);
        double fall=t/LAND,impact=t-LAND,blast=t-BREAK;
        double height=t<LAND?(h/(2*scale)+70)*(1-fall*fall):Math.abs(Math.sin(impact*19))*25*Math.exp(-impact*12);
        if(blast<0){
            for(int i=0;i<9;i++)shadow(g,first[i],height,letters[i].width);
            for(int i=8;i>=0;i--)letter(g,i,first[i],height,1,0);
            if(t>=DROP){
                double f=unit((t-DROP)/(CONTACT-DROP)),bounce=t-CONTACT;
                double altitude=bounce<0?(h/(2*scale)-40)*(1-f*f):Math.abs(Math.sin(bounce*23))*16*Math.exp(-bounce*12);
                charge(g,t,altitude);
            }
        }else{
            if(blast>.18){
                double s=1.36*ease((blast-.18)/.32);
                for(int i:mark)shadow(g,last[i],0,letters[i].width*s);
                for(int i:mark)letter(g,i,last[i],0,s,0);
            }
            explosion(g,blast);
        }
        g.dispose();
        g=(Graphics2D)graphics.create();
        Style.smooth(g);
        g.setFont(new Font("SansSerif",Font.PLAIN,12));
        g.setColor(new Color(0x737679));
        String hint="按任意键跳过";
        g.drawString(hint,w-28-g.getFontMetrics().stringWidth(hint),h-24);
        g.dispose();
    }
}
