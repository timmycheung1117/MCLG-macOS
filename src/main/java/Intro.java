import java.awt.*;
import java.awt.event.*;
import java.util.Random;
import java.awt.font.FontRenderContext;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import javax.swing.*;

// A fixed timeline makes the landing and explosion independent of the display refresh rate.
final class Intro extends JPanel implements KeyEventDispatcher {
    static final double END=1.95;
    static final double LAND=.39,BREAK=.79;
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
    private record Block(Shape face,double width,BufferedImage print){}
    private record Fragment(Shape piece,double x,double y,double vx,double vy,double spin,double tumble){}
    private static final Block[] letters=new Block[11];
    private static final double[] first=new double[11],last=new double[11];
    private static final ArrayList<Fragment> debris=new ArrayList<>();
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
            letters[i]=new Block(face,face.getBounds2D().getWidth(),print(face,i>=9));
        }
        arrange(first,new int[]{0,1,2,3,4,5,6,7,8},1,10);
        arrange(last,mark,1.36,11);
        var rand=new Random(981);
        for(int i=1;i<=8;i++)if(i!=4)fracture(i,rand);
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
    // Cut each disappearing letter along an irregular triangular mesh. The fragments
    // retain the real edges and counters of the original letter, including curves.
    private static void fracture(int id,Random r){
        var grid=new Point2D.Double[5][4];
        double w=letters[id].width;
        for(int j=0;j<5;j++)for(int k=0;k<4;k++){
            grid[j][k]=new Point2D.Double(-w/2-1+(w+2)*(k+(k==0||k==3?0:r.nextDouble()*.65-.32))/3,
                -101+j*25.5+(j==0||j==4?0:r.nextDouble()*15-7));
        }
        for(int j=0;j<4;j++)for(int k=0;k<3;k++){
            var corners=new Point2D.Double[]{grid[j][k],grid[j][k+1],grid[j+1][k+1],grid[j+1][k]};
            int side=r.nextInt(2);
            for(int n=0;n<2;n++){
                var cut=new Path2D.Double();
                for(int i=0;i<3;i++){
                    var p=corners[(side+n*2+i)%4];
                    if(i==0)cut.moveTo(p.x,p.y);else cut.lineTo(p.x,p.y);
                }
                cut.closePath();
                var piece=new Area(letters[id].face);piece.intersect(new Area(cut));
                if(piece.isEmpty())continue;
                var b=piece.getBounds2D();
                double x=b.getCenterX(),y=b.getCenterY();
                piece.transform(AffineTransform.getTranslateInstance(-x,-y));
                debris.add(new Fragment(new Path2D.Double(piece),first[id]+x,y,
                    first[id]*.67+x*6+r.nextGaussian()*120,-195-r.nextDouble()*485,
                    r.nextGaussian()*10,5+r.nextDouble()*10));
            }
        }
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
    private static void scatter(Graphics2D g,double t){
        if(t<0||t>.72)return;
        var a=(Graphics2D)g.create();
        var base=a.getTransform();
        double fade=1-ease((t-.21)/.46);
        a.setComposite(AlphaComposite.SrcOver.derive((float)fade));
        for(var bit:debris){
            double x=bit.x+bit.vx*t,y=bit.y+bit.vy*t+820*t*t;
            if(y>0){
                double contact=(-bit.vy+Math.sqrt(bit.vy*bit.vy-3280*bit.y))/1640;
                double rest=t-contact;
                y=Math.min(0,rest*(820*rest-(bit.vy+1640*contact)*.3));
            }
            double side=Math.cos(bit.tumble*t);
            a.setTransform(base);a.translate(x,y-6);a.rotate(bit.spin*t);
            double size=1-.75*ease(t/.67);
            a.scale(size*side,size);
            a.setColor(side>0?new Color(0x23272c):new Color(0x697077));
            a.fill(bit.piece);
        }
        a.dispose();
    }
    static void draw(Graphics2D graphics,int w,int h,double t){
        var g=(Graphics2D)graphics.create();
        Style.smooth(g);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.setPaint(new LinearGradientPaint(0,0,0,h,new float[]{0,.56f,1},
            new Color[]{new Color(0xebecea),new Color(0xfafaf8),new Color(0xeeeeeb)}));
        g.fillRect(0,0,w,h);
        g.setFont(new Font("SansSerif",Font.PLAIN,12));
        g.setColor(new Color(0x737679));
        String hint="按任意键跳过";
        g.drawString(hint,w-28-g.getFontMetrics().stringWidth(hint),h-24);
        double scale=Math.min(w/960.,h/600.);
        g.translate(w/2.,h*.5+scale*59);g.scale(scale,scale);
        double fall=t/LAND,impact=t-LAND,blast=t-BREAK;
        double height=t<LAND?388*(1-fall*fall):Math.abs(Math.sin(impact*19))*25*Math.exp(-impact*12);
        double move=ease(blast/.48);
        for(int id=0;id<9;id++)if(id==0||id==4||blast<0){
            double x=first[id]+(last[id]-first[id])*move;
            shadow(g,x,height,letters[id].width*(1+.36*move));
        }
        if(blast<0){
            for(int i=8;i>=0;i--)letter(g,i,first[i],height,1,0);
        }else{
            scatter(g,blast);
            for(int i:mark){
                if(i<9){
                    letter(g,i,first[i]+(last[i]-first[i])*move,0,1+.36*move,0);
                }else{
                    double age=blast-(i==9?.045:.095);
                    if(age<=0)continue;
                    double u=unit(age/.46),lift=426*u*(1-u),s=1.36*ease(age/.19);
                    double start=first[i==9?5:7];
                    double x=start+(last[i]-start)*ease(u);
                    if(age>.46)lift=Math.abs(Math.sin((age-.46)*23))*14*Math.exp(-(age-.46)*13);
                    shadow(g,x,lift,letters[i].width*s);
                    letter(g,i,x,lift,s,(i==9?-.22:.21)*(1-ease(u)));
                }
            }
        }
        g.dispose();
    }
}
