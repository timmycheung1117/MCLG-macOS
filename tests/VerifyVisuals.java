import java.awt.image.BufferedImage;
import javax.swing.SwingUtilities;

class VerifyVisuals {
    static void check(boolean ok){if(!ok)throw new AssertionError();}
    static BufferedImage paint(Landscape panel){
        var image=new BufferedImage(panel.getWidth(),panel.getHeight(),BufferedImage.TYPE_INT_RGB);
        var g=image.createGraphics();
        panel.paint(g);g.dispose();
        return image;
    }
    static void test(){
        var panel=new Landscape();panel.setSize(340,200);
        int original=paint(panel).getRGB(180,90);
        panel.picture=new BufferedImage(100,100,BufferedImage.TYPE_INT_ARGB);
        var transparent=paint(panel);
        for(int y=0;y<200;y++)for(int x=0;x<340;x++)check(transparent.getRGB(x,y)==Style.bg.getRGB());
        var g=panel.picture.createGraphics();g.setColor(java.awt.Color.ORANGE);g.fillRect(0,0,100,100);g.dispose();
        var full=paint(panel);
        for(int y=0;y<200;y++)for(int x=0;x<340;x++)check(full.getRGB(x,y)==java.awt.Color.ORANGE.getRGB());
        panel.picture=null;
        check(paint(panel).getRGB(180,90)==original);
        check(Intro.LAND<Intro.DROP&&Intro.DROP<Intro.CONTACT&&Intro.CONTACT<Intro.BREAK&&Intro.BREAK<Intro.END);
        var frame=new BufferedImage(960,600,BufferedImage.TYPE_INT_RGB);
        g=frame.createGraphics();
        for(double time:new double[]{0,Intro.LAND,Intro.DROP,Intro.CONTACT,Intro.BREAK,Intro.BREAK+.25,Intro.END}){
            Intro.draw(g,960,600,time);
            if(time==Intro.CONTACT){
                var slat=new java.awt.Color(frame.getRGB(436,188));
                check(slat.getRed()>200&&slat.getGreen()<165&&slat.getBlue()<145);
                check(new java.awt.Color(frame.getRGB(434,206)).getGreen()>220);
            }
        }
        g.dispose();
        System.out.println("PASS custom wallpaper, transparency, reset and opening sequence");
    }
    public static void main(String[] args)throws Exception{SwingUtilities.invokeAndWait(VerifyVisuals::test);}
}
