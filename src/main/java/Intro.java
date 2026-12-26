import java.awt.*;
import java.awt.event.*;
import java.util.Random;
import java.awt.font.FontRenderContext;
import java.awt.geom.*;
import java.awt.image.BufferedImage;

import javax.swing.*;
import javax.sound.sampled.*;
import java.io.BufferedInputStream;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

// A fixed timeline makes the landing and explosion independent of the display refresh rate.
final class Intro extends JPanel implements KeyEventDispatcher {
    static final double END=4.90;
    static final double LAND=.62,DROP=1.32,CONTACT=1.99,BREAK=2.59,REVEAL=2.85,CLEAR=3.93;
    private final Timer timer=new Timer(16,e->tick());
    private final JFrame frame;
    private final Runnable done;
    private final boolean sound;
    private final CountDownLatch stopped=new CountDownLatch(1);
    private long start;
    private boolean finished;
    Intro(JFrame frame,boolean sound,Runnable done){
        this.frame=frame;this.sound=sound;this.done=done;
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
        finished=true;timer.stop();stopped.countDown();
        KeyboardFocusManager.getCurrentKeyboardFocusManager().removeKeyEventDispatcher(this);
        setVisible(false);
        SwingUtilities.invokeLater(done);
    }
    // Open the mixer off the Swing thread. Seek past device startup latency and
    // keep a single clock for the landing, fuse and explosion, even on slow Macs.
    private void playTrack(){
        try(var raw=Intro.class.getResourceAsStream("/intro.wav")){
            if(raw==null)return;
            try(var input=AudioSystem.getAudioInputStream(new BufferedInputStream(raw));
                var clip=AudioSystem.getClip()){
                clip.open(input);
                long elapsed=(System.nanoTime()-start)/1000;
                if(stopped.getCount()==0||elapsed>=clip.getMicrosecondLength())return;
                clip.setMicrosecondPosition(elapsed);
                clip.start();
                stopped.await(clip.getMicrosecondLength()-elapsed,TimeUnit.MICROSECONDS);
                clip.stop();
                clip.flush();
            }
        }catch(InterruptedException interrupted){Thread.currentThread().interrupt();}
        catch(Exception unavailable){/* Audio devices are optional. Keep playing the animation. */}
    }
    protected void paintComponent(Graphics g){
        if(start==0){
            start=System.nanoTime();
            if(sound&&!finished){
                var player=new Thread(this::playTrack,"MCLG intro audio");
                player.setDaemon(true);player.start();
            }
        }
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
        g.translate(0,22);
        shadow(g,0,altitude,106);
        g.translate(0,-altitude);
        g.rotate(-.28*(1-f));
        g.scale(5+.6*pulse,5+.6*pulse);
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
        for(int y:new int[]{0,16}){
            rect(g,0x563531,0,y,19,3);
            rect(g,0x887676,0,y,19,1);
            for(int x:new int[]{1,16}){
                rect(g,0xb4aa9e,x,y,2,2);
                rect(g,0xede5d5,x,y,1,1);
            }
        }
        rect(g,0x493539,10,-3,5,2);rect(g,0x2d3039,12,-6,1,4);
        rect(g,0x2d3039,13,-7,3,2);
        int spark=15+(int)(t*20)%2;
        rect(g,0xff8327,spark,-9,3,3);rect(g,0xfff699,spark,-9,2,2);
        for(int i=0;i<5;i++){
            double a=i*1.25+t*6;
            rect(g,0xffae32,16+(int)(4*Math.cos(a)),-8+(int)(4*Math.sin(a)),1,1);
        }
        if(t>=CONTACT){
            g.setColor(new Color(255,255,240,(int)(pulse*156+90*(.5-.5*Math.cos(30*(t-CONTACT))))));
            g.fillPolygon(new int[]{0,6,25,25,19,0},new int[]{0,-3,-3,16,19,19},6);
        }
        g.dispose();
    }
    // Each frame accumulates moving fire and smoke on the same square grid. No sprites.
    private static final int CELL=7, COLS=144, ROWS=60, FLOOR=9;
    private static final Color[] HEAT=palette(0xbd3820,0xf45517,0xff9120,0xffc637,0xffec81,0xfffae0,0xfffef6);
    private static final Color[] ASH=palette(0x404350,0x5e626e,0x808590,0xa0a5ae,0xc2c6cc,0xe2e4e6,0xfefefe);
    private static Color[] palette(int... rgb){
        var colors=new Color[rgb.length];
        for(int i=0;i<rgb.length;i++)colors[i]=new Color(rgb[i]);
        return colors;
    }
    // A turbulent edge is tied to the moving particle, so it doesn't flicker between frames.
    private static void cloud(float[] field,double x,double y,double radius,double strength,double phase){
        if(radius<.55)return;
        int left=Math.max(1,(int)(x-radius)),right=Math.min(COLS-2,(int)(x+radius));
        int top=Math.max(1,(int)(y-radius)),bottom=Math.min(ROWS-2,(int)(y+radius));
        for(int j=top;j<=bottom;j++){
            double dy=(j-y)/radius;
            double shear=.16*Math.sin(phase+5*dy);
            for(int i=left;i<=right;i++){
                double dx=(i-x)/radius+shear*(.45+.55*Math.sin(phase));
                double amount=1-dy*dy-dx*dx+.1*Math.sin(dx*9+phase)*Math.cos(dy*8-phase);
                if(amount>0)field[j*COLS+i]+=strength*amount*amount;
            }
        }
    }
    private static void explosion(Graphics2D base,double t){
        if(t<0||t>=CLEAR-BREAK)return;
        var g=(Graphics2D)base.create();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_OFF);
        var rng=new Random(581);
        var smoke=new float[COLS*ROWS];
        var fire=new float[COLS*ROWS];
        // Time is relative to ignition. The front rolls outwards and then rises.
        double cx=COLS/2.,cy=ROWS-FLOOR-5;
        for(int i=0;i<56;i++){
            double a=i*2.4,delay=.16*rng.nextDouble(),age=t-delay;
            double speed=9+rng.nextDouble()*40,life=.67+rng.nextDouble()*.5;
            double size=6+rng.nextDouble()*10,rise=5+12*rng.nextDouble();
            if(age<0||age>=life)continue;
            double u=age/life,spread=1-Math.exp(-6*age);
            double x=cx+Math.cos(a)*speed*spread+6*Math.sin(4*age+a)*age;
            double y=cy-Math.abs(Math.sin(a))*speed*.46*spread-rise*age+4*Math.cos(a*3);
            double r=size*(.32+.68*ease(age/.24))*(1-ease((u-.53)/.47));
            cloud(smoke,x,y,r,1,a+u*3);
            // Cut a moving pocket through the plume as it curls back on itself.
            double curl=a+u*3;
            cloud(smoke,x+.37*r*Math.cos(curl),y+.28*r*Math.sin(curl),r*.85,-1.8*ease((u-.18)/.44),a-u*2);
        }
        // Dense foreground smoke hides the title's first frame. The pockets open
        // at different times to reveal the stationary letters underneath.
        if(t<1.09){
            for(int i=-4;i<=4;i++)for(int row=0;row<2;row++){
                double phase=i*3.7+row*1.9;
                double u=ease((t-.30-.085*Math.cos(phase))/.70);
                double x=cx+i*(8+3*u)+2*u*Math.sin(phase+t*6);
                double y=cy+1-11*row-u*(13+9*row+6*Math.sin(phase));
                double r=15*ease((t-.08)/.17)*(1-u);
                cloud(smoke,x,y,r,1.35,phase+t*4);
            }
        }
        // A white-hot core and short jets extinguish from the tips inwards.
        double heat=1-ease((t-.11)/.45);
        cloud(fire,cx,cy-3,19*(.35+.65*ease(t/.13))*heat,4,t*8);
        for(int i=0;i<30;i++){
            double a=i*2.4,reach=10+29*rng.nextDouble(),life=.27+.32*rng.nextDouble();
            double size=3+6*rng.nextDouble(),u=t/life;
            if(u>=1)continue;
            double travel=reach*(1-Math.exp(-10*t));
            for(int k=1;k<=4;k++){
                double step=k*.25;
                double x=cx+Math.cos(a)*travel*step;
                double y=cy-Math.abs(Math.sin(a))*travel*.64*step-24*t*t+Math.sin(a*4)*4;
                cloud(fire,x,y,size*(1-.6*ease(u)),(1.4-step)*2*(1-u),a+t*12);
            }
        }
        // The flash hits the floor before the smoke rolls over it.
        if(heat>0){
            for(int i=0;i<8;i++){
                double width=(47-i*5)*(1-Math.exp(-26*t));
                g.setColor(new Color(255,180+i*10,65+i*20,(int)((16+5*i)*heat)));
                for(int row=0;row<15-i;row++){
                    double v=(row-3.)/(12-i);
                    int w=(int)(width*Math.sqrt(1-v*v));
                    g.fillRect(-w*CELL,row*CELL,2*w*CELL,CELL);
                }
            }
        }
        // Quantized lighting: bright, broken rims above shadowed folds. Draw runs
        // instead of individual cells to reduce the number of calls on the UI thread.
        g.translate(-cx*CELL,-(ROWS-FLOOR)*CELL);
        for(int y=1;y<ROWS-1;y++){
            Color previous=null;
            int start=0;
            for(int x=1;x<COLS;x++){
                int p=y*COLS+x;
                Color color=null;
                if(fire[p]>.09){
                    color=HEAT[Math.min(6,(int)(fire[p]*3.6))];
                }else if(smoke[p]>.12){
                    double slope=smoke[p+COLS]-smoke[p-COLS]+.45*(smoke[p+1]-smoke[p-1]);
                    double light=.47+.29*slope+.27*unit(t)+.12*Math.cos(x*.35+Math.sin(y*.4)*2+t*3);
                    if(smoke[p]<.35&&slope>0)light=1;
                    color=ASH[(int)(unit(light)*6+.5)];
                }
                if(previous!=color){
                    if(previous!=null){
                        g.setColor(previous);g.fillRect(start*CELL,y*CELL,(x-start)*CELL,CELL);
                    }
                    previous=color;start=x;
                }
            }
        }
        // Short, hollow arcs from separate pressure fronts sweep through the smoke.
        for(int i=0;i<9;i++){
            double age=t-.05-(i%3)*.072;
            if(age<=0||age>=.44)continue;
            double u=age/.44,angle=i*2.4;
            double x=cx+Math.cos(angle)*(12+i*4)*(1-Math.exp(-9*age));
            double y=cy-3-Math.abs(Math.sin(angle))*17*u-12*age;
            double r=(4+i%4*2)*Math.sin(Math.PI*u*.87)+3;
            double dx=Math.cos(angle)*(1-u)*.6,dy=-.48*(1-u);
            for(int j=(int)(y-r);j<=y+r;j++)for(int k=(int)(x-r);k<=x+r;k++){
                double a=(k-x)/r,b=(j-y)/r;
                if(a*a+b*b>1||(a+dx)*(a+dx)+(b+dy)*(b+dy)<.78+.42*u)continue;
                g.setColor(b<.2?ASH[6]:ASH[5]);g.fillRect(k*CELL,j*CELL,CELL,CELL);
            }
        }
        // Glowing cinders leave short trails, cool in flight and bounce on the ground.
        for(int i=0;i<128;i++){
            double angle=rng.nextDouble()*Math.PI,speed=20+104*rng.nextDouble();
            double vx=Math.cos(angle)*speed,vy=-Math.sin(angle)*speed*.86;
            double age=t-.13*rng.nextDouble(),life=.28+.62*rng.nextDouble();
            if(age<=0||age>life)continue;
            double contact=(-vy+Math.sqrt(vy*vy+4*92*5))/(2*92);
            for(int k=2;k>=0;k--){
                double a=age-k*.014;
                if(a<=0||k!=0&&age>life*.62)continue;
                double y=a<contact?cy+vy*a+92*a*a:cy+5+Math.min(0,(a-contact)*(92*(a-contact)-.32*(vy+184*contact)));
                int x=(int)Math.round(cx+vx*a);
                int d=i%6==0&&age<life*.6?2:1;
                g.setColor(i%4==0?ASH[k]:HEAT[(int)(5*unit(1-age/life-k*.23))]);
                g.fillRect(x*CELL,(int)Math.round(y)*CELL,d*CELL,d*CELL);
            }
        }
        g.dispose();
    }
    private static double bounce(double elapsed,double duration,double height){
        if(elapsed<0||elapsed>duration)return 0;
        double f=elapsed/duration;
        return height*4*f*(1-f);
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
        double height=t<LAND?(h/(2*scale)+70)*(1-fall*fall):bounce(impact,.17,10)+bounce(impact-.17,.09,2);
        if(blast<0){
            for(int i=0;i<9;i++)shadow(g,first[i],height,letters[i].width);
            for(int i=8;i>=0;i--)letter(g,i,first[i],height,1,0);
            if(t>=DROP){
                double f=unit((t-DROP)/(CONTACT-DROP)),sinceContact=t-CONTACT;
                double altitude=sinceContact<0?(h/(2*scale)+110)*(1-f*f):bounce(sinceContact,.19,14)+bounce(sinceContact-.19,.10,3);
                charge(g,t,altitude);
            }
        }else{
            // The blast travels through the word, pushing the outer letters away last.
            for(int i=0;i<9;i++){
                double age=Math.max(0,blast-Math.abs(first[i])*.00034);
                if(age>=.14)continue;
                double direction=first[i]/320;
                g.setComposite(AlphaComposite.SrcOver.derive((float)(1-ease(age/.14))));
                letter(g,i,first[i]+direction*blast*blast*1100,age*(380-600*age),1,direction*age*2);
            }
            g.setComposite(AlphaComposite.SrcOver);
            if(t>=REVEAL){
                for(int i:mark)shadow(g,last[i],0,letters[i].width*1.36);
                for(int i:mark)letter(g,i,last[i],0,1.36,0);
            }
            if(t<CLEAR)explosion(g,blast);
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
