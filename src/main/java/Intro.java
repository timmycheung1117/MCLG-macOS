import java.awt.*;
import java.awt.event.*;
import java.util.Random;
import javax.swing.*;

// A fixed timeline makes the landing and explosion independent of the display refresh rate.
final class Intro extends JPanel implements KeyEventDispatcher {
    // M I N E C R A F T L G, each drawn on a 5 × 7 grid.
    private static final String[] GLYPHS={
        "10001 11011 10101 10101 10001 10001 10001",
        "11111 00100 00100 00100 00100 00100 11111",
        "10001 11001 11001 10101 10011 10011 10001",
        "11111 10000 10000 11110 10000 10000 11111",
        "01111 11000 10000 10000 10000 11000 01111",
        "11110 10001 10001 11110 10100 10010 10001",
        "01110 11011 10001 10001 11111 10001 10001",
        "11111 10000 10000 11110 10000 10000 10000",
        "11111 00100 00100 00100 00100 00100 00100",
        "10000 10000 10000 10000 10000 10000 11111",
        "01111 11000 10000 10111 10001 11001 01111"
    };
    static final double END=2.85;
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
        start=System.nanoTime();timer.start();
    }
    public boolean dispatchKeyEvent(KeyEvent e){
        if(!frame.isActive())return false;
        if(e.getID()==KeyEvent.KEY_PRESSED)finish();
        e.consume();return true;
    }
    private double seconds(){return (System.nanoTime()-start)/1e9;}
    private void tick(){if(seconds()>=END)finish();else repaint();}
    private void finish(){
        if(finished)return;
        finished=true;timer.stop();
        KeyboardFocusManager.getCurrentKeyboardFocusManager().removeKeyEventDispatcher(this);
        setVisible(false);
        SwingUtilities.invokeLater(done);
    }
    protected void paintComponent(Graphics g){draw((Graphics2D)g,getWidth(),getHeight(),seconds());}
    private static double unit(double t){return Math.max(0,Math.min(1,t));}
    private static double ease(double t){t=unit(t);return t*t*(3-2*t);}
    private static void letter(Graphics2D g,int index,double x,double y,double scale){
        var a=(Graphics2D)g.create();
        a.translate(Math.round(x),Math.round(y));a.scale(scale,scale);a.translate(-35,-104);
        String grid=GLYPHS[index];
        for(int depth=2;depth>=0;depth--){
            for(int i=0;i<grid.length();i++){
                if(grid.charAt(i)!='1')continue;
                int col=i%6*14,row=i/6*14;
                if(depth==2)Landscape.rect(a,0x102342,col-3,row-3,20,26);
                else if(depth==1)Landscape.rect(a,index>=9?0x156688:0x6378aa,col,row+6,14,14);
                else{
                    Landscape.rect(a,index>=9?0x62f2dc:0xe5f1ff,col,row,14,14);
                    if(i<6||grid.charAt(i-6)!='1')Landscape.rect(a,0xffffff,col,row,14,3);
                }
            }
        }
        a.dispose();
    }
    static void draw(Graphics2D graphics,int w,int h,double t){
        var g=(Graphics2D)graphics.create();
        g.drawImage(Landscape.panorama,0,0,w,h,null);
        g.setColor(new Color(7,20,58,78));g.fillRect(0,0,w,h);
        double scale=Math.min(w/960.,h/600.);
        g.translate(w/2.,h*.62);g.scale(scale,scale);
        var random=new Random(348);
        double impact=t-.62,blast=t-1.23;
        double shake=impact<0?0:Math.sin(impact*76)*8*Math.exp(-impact*14);
        g.translate(0,shake);
        // A terraced edge gives the letters a solid landing plane.
        for(int x=-432;x<432;x+=24){
            int edge=432-Math.abs(x+12);
            int drop=Math.min(50,edge/2)+random.nextInt(3)*8;
            Landscape.rect(g,0x101f42,x,0,24,drop);
            Landscape.rect(g,0x294676,x,0,24,drop/2);
            Landscape.rect(g,0x5486af,x,0,24,8+random.nextInt(3)*4);
            Landscape.rect(g,0x9bcbe4,x,-1,24,9);
            Landscape.rect(g,0xe9faff,x,-2,24,5);
        }
        double y=impact<0?-440*(1-Math.pow(t/.62,2)):-Math.abs(Math.sin(impact*14))*36*Math.exp(-impact*7);
        if(impact>=0&&impact<.5){
            for(int i=0;i<90;i++){
                double speed=random.nextDouble()*280;
                int size=(int)(7*(1-impact*2));
                Landscape.rect(g,0xbfe8ff,(int)((random.nextDouble()-.5)*(750+300*impact)),(int)Math.min(0,impact*(520*impact-speed)),size,size);
            }
        }
        double move=ease(blast/.67);
        for(int n=0;n<9;n++){
            double x=(n-4)*88;
            if(n==0||n==4){
                x+=(n==0?187:-55)*move;
                letter(g,n,x,y,1+.25*move);
            }else if(blast<0)letter(g,n,x,y,1);
            else if(blast<1){
                String grid=GLYPHS[n];
                for(int i=0;i<grid.length();i++)if(grid.charAt(i)=='1'){
                    double vx=random.nextGaussian()*230+x*.35,vy=-120-random.nextDouble()*530;
                    double px=x+(i%6-2)*14+vx*blast,py=-98+i/6*14+vy*blast+640*blast*blast;
                    int size=(int)(15*(1-blast));
                    var bit=(Graphics2D)g.create();
                    bit.translate(px,py);bit.rotate(vx*.03*blast);
                    Landscape.rect(bit,0x253958,-size/2,3-size/2,size,size);
                    Landscape.rect(bit,blast<.08?0xffffff:i%3==0?0xffba68:0xd7edff,-size/2,-size/2,size,size);
                    bit.dispose();
                }
            }
        }
        if(blast>=0){
            for(int i=0;i<2;i++){
                double age=blast-.035-i*.065;
                if(age<0)continue;
                double u=unit(age/.65);
                double lift=age>.65?Math.abs(Math.sin((age-.65)*17))*12*Math.exp(-10*(age-.65)):540*u*(1-u);
                double x=(i==0?88:264)+(i==0?-33:-99)*ease(u);
                letter(g,9+i,x,-lift,1.25*ease(age/.27));
            }
        }
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setFont(new Font("SansSerif",Font.PLAIN,14));
        String skip="按任意键跳过";
        int width=g.getFontMetrics().stringWidth(skip);
        g.setColor(new Color(8,24,54,160));g.fillRoundRect(-width/2-18,151,width+36,34,30,30);
        g.setColor(Color.WHITE);g.drawString(skip,-width/2,173);
        g.dispose();
    }
}
