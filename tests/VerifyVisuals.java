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
        check(Intro.DROP-Intro.LAND>=.65&&Intro.CONTACT<Intro.BREAK&&Intro.BREAK<Intro.REVEAL&&Intro.REVEAL<Intro.CLEAR);
        var settled=frame(Intro.DROP-.1);
        var landed=frame(Intro.CONTACT);
        check(warmPixels(settled)<10&&warmPixels(landed)>900);
        // The box covers part of the word, extends below its baseline, and leaves
        // both outer letters intact.
        check(settled.getRGB(130,315)==landed.getRGB(130,315));
        check(settled.getRGB(815,315)==landed.getRGB(815,315));
        check(settled.getRGB(450,325)!=landed.getRGB(450,325));
        check(settled.getRGB(450,367)!=landed.getRGB(450,367));
        var flash=frame(Intro.BREAK+.17);
        check(warmPixels(flash)>5000);
        var finalTitle=frame(Intro.END-.1);
        check(changed(frame(Intro.CLEAR),finalTitle)==0);
        check(bluePixels(frame(Intro.REVEAL))==0);
        var partial=frame(Intro.BREAK+.64);
        check(bluePixels(partial)>1000&&bluePixels(partial)<bluePixels(finalTitle));
        // Every exposed blue pixel must be identical to the final frame: no fade or zoom.
        for(int x=0;x<960;x++)for(int y=0;y<600;y++){
            int rgb=partial.getRGB(x,y);
            if((rgb&255)-(rgb>>16&255)>100)check(rgb==finalTitle.getRGB(x,y));
        }
        try(var wav=javax.sound.sampled.AudioSystem.getAudioInputStream(Intro.class.getResource("/intro.wav"))){
            var pcm=wav.readAllBytes();
            check(wav.getFormat().getFrameSize()==2&&wav.getFormat().getFrameRate()==24000);
            check(pcm.length==Math.round(48000*Intro.END));
            for(double cue:new double[]{Intro.LAND,Intro.CONTACT,Intro.BREAK}){
                int pos=(int)Math.round(24000*cue);
                check(peak(pcm,pos,pos+2400)>2000);
            }
            check(peak(pcm,0,13500)<100&&peak(pcm,37000,46500)<100);
        }catch(Exception e){throw new AssertionError(e);}
        System.out.println("PASS wallpaper, landing, partial smoke reveal without fade, audio timing");
    }
    static int peak(byte[] pcm,int start,int end){
        int max=0;
        for(int i=start;i<end;i++)max=Math.max(max,Math.abs((pcm[i*2]&255)|(pcm[i*2+1]<<8)));
        return max;
    }
    static BufferedImage frame(double t){
        var result=new BufferedImage(960,600,BufferedImage.TYPE_INT_RGB);
        var g=result.createGraphics();Intro.draw(g,960,600,t);g.dispose();
        return result;
    }
    static int changed(BufferedImage a,BufferedImage b){
        int n=0;
        for(int y=0;y<600;y++)for(int x=0;x<960;x++)if(a.getRGB(x,y)!=b.getRGB(x,y))n++;
        return n;
    }
    static int warmPixels(BufferedImage image){return count(image,true);}
    static int bluePixels(BufferedImage image){return count(image,false);}
    static int count(BufferedImage image,boolean warm){
        int n=0;
        for(int y=0;y<600;y++)for(int x=0;x<960;x++){
            int rgb=image.getRGB(x,y),red=rgb>>16&255,blue=rgb&255;
            if((warm?red-blue:blue-red)>100)n++;
        }
        return n;
    }
    public static void main(String[] args)throws Exception{SwingUtilities.invokeAndWait(VerifyVisuals::test);}
}
