import javax.swing.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.util.Random;

class Landscape extends JPanel {
    static Color c(int rgb){return new Color(rgb);}
    static BufferedImage logo(){
        var img=new BufferedImage(256,256,BufferedImage.TYPE_INT_ARGB);
        Graphics2D g=img.createGraphics();
        var r=new Random(31);
        for(int face=0;face<3;face++){
            Graphics2D a=(Graphics2D)g.create();
            if(face==0)a.transform(new java.awt.geom.AffineTransform(7.5,3.25,-7.5,3.25,128,6));
            else if(face==1)a.transform(new java.awt.geom.AffineTransform(7.5,3.25,0,8.5,8,58));
            else a.transform(new java.awt.geom.AffineTransform(7.5,-3.25,0,8.5,128,110));
            a.setColor(c(face==0?0x81bc48:0x81593a));a.fillRect(0,0,16,16);
            int[] grass={0x9dda44,0x72b638,0x88c844,0xa3d953,0x6ba93d};
            int[] dirt={0x956136,0x805432,0xb57b4d,0x9d6643,0xb18157};
            for(int x=0;x<16;x++){
                int depth=3+r.nextInt(3);
                for(int y=0;y<16;y++){
                    var color=c((face==0||y<depth?grass:dirt)[r.nextInt(5)]);
                    a.setColor(face==2?color.darker():color);a.fillRect(x,y,1,1);
                }
            }
            if(face==1){
                a.translate(0.55,6.1);a.scale(.74,1.23);
                String[] letters={"10001 111 100 1111","11011 100 100 1000","10101 100 100 1011","10001 100 100 1001","10001 111 111 1111"};
                for(int offset=1;offset>=0;offset--){
                    a.setColor(offset==1?c(0x422916):Color.WHITE);
                    for(int row=0;row<5;row++)for(int x=0;x<letters[row].length();x++)if(letters[row].charAt(x)=='1')
                        a.fillRect(x,row+offset,1,1);
                }
            }
            a.dispose();
        }
        g.dispose();return img;
    }
    static final int W=480,H=350;
    static void pine(Graphics2D g,int x,int y,int h,int dark,int light){
        g.setColor(c(dark));g.fillRect(x-h/36,y-h,h/18+1,h);
        for(int j=0;j<7;j++){
            int t=y-h+j*h/10,w=h*(j+2)/43+1;
            for(int i=0;i<5;i++){
                int b=w*(i+1)/5;
                g.setColor(c(dark));g.fillRect(x-b,t+i*h/26,2*b+1,h/26+2);
                g.setColor(c(light));g.fillRect(x-b,t+i*h/26,Math.max(1,b/3),h/26+1);
            }
        }
    }
    static void rect(Graphics2D g,int rgb,int x,int y,int w,int h){
        g.setColor(c(rgb));g.fillRect(x,y,w,h);
    }
    static void cabin(Graphics2D g){
        rect(g,0x172a4b,99,207,76,18);
        rect(g,0x774952,100,185,42,35);
        rect(g,0x443453,142,186,26,34);
        for(int y=190;y<220;y+=5){
            rect(g,0x573449,99,y,43,1);rect(g,0x242640,142,y,27,1);
        }
        rect(g,0x283053,150,157,7,20);rect(g,0x899dbf,148,156,10,3);
        for(int i=0;i<13;i++){
            int y=164+i*2;
            rect(g,0x604356,121-i*2,y,4+i*4,2);
            rect(g,0x283454,120+i*2,y,29,2);
            rect(g,0x172849,116-i*2,y,6,4);
            rect(g,0x94a8d9,115-i*2,y-1,6,2);
            rect(g,0xa3b7da,120+i*2,y,6,2);
            if(i==0)rect(g,0xc6d8ee,119,163,31,2);
        }
        rect(g,0x182442,90,190,10,3);rect(g,0x13213e,144,190,31,3);
        rect(g,0x1c2341,117,198,10,22);
        for(int[] p:new int[][]{{104,198},{130,198},{151,198},{118,179}}){
            int x=p[0],y=p[1];
            g.setPaint(new RadialGradientPaint(x+4,y+5,15,new float[]{0,1},new Color[]{new Color(255,157,70,142),new Color(255,123,54,0)}));g.fillRect(x-11,y-10,30,30);
            rect(g,0xff9949,x,y,8,10);rect(g,0xffea99,x+1,y+1,6,7);rect(g,0xa95038,x+3,y,1,10);rect(g,0xa95038,x,y+4,8,1);
        }
        rect(g,0xffbc57,119,200,6,9);rect(g,0x8595ba,93,220,81,2);
        for(int i=0;i<10;i++){g.setColor(new Color(214,203,219,88-i*8));g.fillRect(152+i*2,151-i*4,3+i,3);}
    }
    static BufferedImage scene(){
        var img=new BufferedImage(W,H,BufferedImage.TYPE_INT_RGB);
        var g=img.createGraphics();var r=new Random(713);
        g.setPaint(new LinearGradientPaint(0,0,0,210,new float[]{0,.34f,.64f,.87f,1},new Color[]{c(0x102047),c(0x344e99),c(0x977fc2),c(0xffad99),c(0xffd49a)}));g.fillRect(0,0,W,H);
        for(int i=0;i<360;i++){
            int x=r.nextInt(W),y=r.nextInt(145);
            g.setColor(new Color(240,250,255,48+r.nextInt(173)));g.fillRect(x,y,1,1);
            if(i%27==0){g.fillRect(x-1,y,3,1);g.fillRect(x,y-1,1,3);}
        }
        g.setPaint(new RadialGradientPaint(300,101,76,new float[]{0,1},new Color[]{new Color(255,223,211,162),new Color(255,199,214,0)}));g.fillRect(220,20,160,160);
        rect(g,0xfff7db,287,88,26,26);
        for(int i=0;i<17;i++){
            int x=r.nextInt(W),y=70+r.nextInt(91);
            if(Math.abs(x-285)<65&&y<116)continue;
            for(int j=0;j<5;j++){g.setColor(new Color(255,195,203,42));g.fillRect(x+r.nextInt(30),y+r.nextInt(7),10+r.nextInt(44),2);}
        }
        int[] palette={0xab80ae,0x706caa,0x485e95,0x243e72};
        for(int k=0;k<4;k++){
            for(int x=0;x<W;x+=2){
                double edge=Math.abs(x-300)/285.;
                double mountain=12*Math.sin(x*.041+k*5)+6*Math.cos(x*.074+k)+3*Math.sin(x*.16+k*2);
                int y=(int)(167+14*k-edge*(92-12*k)+mountain+r.nextInt(3));
                y=y/2*2;
                rect(g,palette[k],x,y,2,H-y);
                if(k<2&&y<141)rect(g,k==0?0xffccce:0xbbb3e1,x,y,2,2+r.nextInt(6)*2);
                if(k>1&&r.nextInt(3)==0)pine(g,x,y+4,7+r.nextInt(15),palette[k],palette[k]);
            }
        }
        for(int x=0;x<W;x+=3){
            int y=204-(int)(Math.abs(x-280)*.14)+r.nextInt(5);
            if(x<172||x>352)pine(g,x,213,224-y+r.nextInt(26),0x1a365d,0x284771);
        }
        cabin(g);
        for(int x=0;x<195;x+=5)rect(g,0x142e54,x,222+r.nextInt(3),5,6);
        for(int y=216;y<H;y++)for(int x=0;x<W;){
            int len=2+r.nextInt(12),offset=(int)(r.nextGaussian()*((y-215)*.065+1));
            int sy=Math.max(0,Math.min(215,215-(int)((y-216)*1.24)+offset));
            int sx=Math.max(0,Math.min(W-1,x+offset));
            var col=new Color(img.getRGB(sx,sy));
            g.setColor(col);g.fillRect(x,y,len,1);x+=len;
        }
        g.setPaint(new GradientPaint(0,216,new Color(79,105,178,77),0,320,new Color(19,40,81,210)));g.fillRect(0,216,W,H);
        for(int i=0;i<1450;i++){
            int x=r.nextInt(W),y=216+r.nextInt(100);
            g.setColor(Math.abs(x-298)<4+r.nextInt(18)?new Color(255,211,189,158):new Color(181,197,255,50));g.fillRect(x,y,r.nextInt(9)+1,1);
        }
        for(int x=0;x<200;x+=4)rect(g,0x11284a,x,220,4,5+r.nextInt(3));
        for(int x=0;x<W;x+=6){
            if(x>126&&x<370){int y=(int)(275+Math.min(x-126,370-x)*.6);rect(g,0x0c1c39,x,y,6,H-y);rect(g,0x203f65,x,y,6,3);continue;}
            int y=(x<126?230+x/3:262-(x-370)/2)+r.nextInt(4);
            rect(g,0x0c1c39,x,y,6,H-y);rect(g,0x295078,x,y,6,3);
        }
        pine(g,28,246,160,0x0e2042,0x254368);pine(g,66,252,117,0x102445,0x27496d);
        pine(g,403,251,91,0x102342,0x27486c);pine(g,447,242,157,0x0a1935,0x192e54);
        pine(g,480,258,198,0x0e1c39,0x203862);
        g.dispose();return img;
    }
    private static class DefaultScene { static final BufferedImage image=scene(); }
    BufferedImage picture;
    Landscape(){setOpaque(false);}
    protected void paintComponent(Graphics graphics){
        var g=(Graphics2D)graphics.create();
        if(picture==null){
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
            g.drawImage(DefaultScene.image,0,0,getWidth(),getHeight(),null);
        }else{
            // Transparent pixels reveal a plain surface, never the previous wallpaper.
            if(picture.getColorModel().hasAlpha()){
                g.setColor(Style.bg);
                g.fillRect(0,0,getWidth(),getHeight());
            }
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            double scale=Math.max(getWidth()/(double)picture.getWidth(),getHeight()/(double)picture.getHeight());
            int w=(int)Math.ceil(picture.getWidth()*scale),h=(int)Math.ceil(picture.getHeight()*scale);
            g.drawImage(picture,(getWidth()-w)/2,(getHeight()-h)/2,w,h,null);
        }
        g.dispose();
    }
}
