import java.awt.*;
import java.awt.geom.*;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.util.*;

class Style extends Library {
    static final Color ink=new Color(0x172942),green=new Color(0x285fd4),mint=new Color(0xe6efff),
        bg=new Color(0xf2f6fc),muted=new Color(0x52657e),white=Color.WHITE;
    static void smooth(Graphics2D g){
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
    }
    static JPanel card(Color fill,int pad){
        var panel=new JPanel(new BorderLayout()){
            protected void paintComponent(Graphics a){
                var g=(Graphics2D)a.create();smooth(g);
                g.setColor(new Color(0,24,43,22));g.fillRoundRect(0,2,getWidth(),getHeight()-2,20,20);
                g.setColor(fill);g.fillRoundRect(0,0,getWidth(),getHeight()-2,20,20);g.dispose();
            }
        };
        panel.setOpaque(false);panel.setBorder(new EmptyBorder(pad,pad,pad+2,pad));return panel;
    }
    static Icon glyph(int idx){
        return new Icon(){
            public int getIconWidth(){return 23;}
            public int getIconHeight(){return 22;}
            public void paintIcon(Component a,Graphics graphics,int x,int y){
                var g=(Graphics2D)graphics.create();smooth(g);g.translate(x+1,y+1);g.setColor(a.getForeground());
                g.setStroke(new BasicStroke(1.65f,BasicStroke.CAP_ROUND,BasicStroke.JOIN_ROUND));
                switch(idx){
                    case 0->{g.drawPolyline(new int[]{1,10,19,17,17,12,12,8,8,3,3},new int[]{9,2,9,8,18,18,12,12,18,18,8},11);}
                    case 1->{g.drawLine(10,2,10,13);g.drawPolyline(new int[]{5,10,15},new int[]{8,13,8},3);g.drawPolyline(new int[]{2,2,18,18},new int[]{13,18,18,13},4);}
                    case 2->{for(int i=0;i<4;i++)g.drawRoundRect(2+i%2*9,2+i/2*9,6,6,2,2);}
                    case 3->{g.drawPolyline(new int[]{2,2,8,10,18,18,2},new int[]{17,4,4,6,6,17,17},7);g.drawLine(7,11,13,11);g.drawLine(10,8,10,14);}
                    case 4->{g.drawOval(6,1,8,8);g.drawArc(2,12,16,12,0,180);}
                    case 5->{for(int i=0;i<3;i++){int t=4+6*i,b=i==1?13:6;g.drawLine(2,t,b-2,t);g.drawOval(b-2,t-2,4,4);g.drawLine(b+2,t,18,t);}}
                    case 8->{g.drawPolygon(new int[]{2,10,18,10},new int[]{6,2,6,10},4);for(int t:new int[]{10,14})g.drawPolyline(new int[]{2,10,18},new int[]{t,t+4,t},3);}
                    case 9->{g.drawOval(6,6,8,8);for(int j=0;j<8;j++){g.drawLine(10,1,10,3);g.rotate(Math.PI/4,10,10);}}
                    case 10->{g.drawRoundRect(2,3,16,14,3,3);g.drawOval(5,6,3,3);g.drawPolyline(new int[]{3,7,12,18},new int[]{15,12,8,15},4);}
                    case 14->{for(int line:new int[]{4,10,16}){g.fillOval(1,line-1,3,3);g.drawLine(7,line,18,line);}}
                    case 13->{var heart=new java.awt.geom.Path2D.Double();heart.moveTo(10,18);
                        heart.curveTo(-9,6,6,-4,10,5);heart.curveTo(14,-4,29,6,10,18);g.draw(heart);}
                    case 12->{g.drawPolygon(new int[]{2,10,18,18,10,2},new int[]{5,1,5,14,19,14},6);g.drawPolyline(new int[]{2,10,18},new int[]{5,9,5},3);g.drawLine(10,9,10,19);g.drawLine(6,3,14,7);}
                    case 11->{g.drawOval(1,1,18,18);g.fillOval(5,5,4,4);g.fillOval(12,5,4,4);g.fillOval(5,12,4,4);}
                    case 6->g.fillPolygon(new int[]{5,17,5},new int[]{2,10,18},3);
                    case 7->{g.drawOval(2,2,16,16);g.drawOval(6,2,8,16);g.drawLine(2,10,18,10);}
                }
                g.dispose();
            }
        };
    }
    static Icon fallback(String title){
        return new Icon(){
            public int getIconWidth(){return 44;}
            public int getIconHeight(){return 44;}
            public void paintIcon(Component c,Graphics graphics,int x,int y){
                var g=(Graphics2D)graphics.create();smooth(g);g.setColor(Color.getHSBColor(Math.floorMod(title.hashCode(),360)/360f,.29f,.72f));
                g.fillRoundRect(x,y,44,44,11,11);g.setColor(white);g.setFont(new Font("SansSerif",1,21));
                String initial=title.isBlank()?"?":title.substring(0,1).toUpperCase(Locale.ROOT);
                g.drawString(initial,x+22-g.getFontMetrics().stringWidth(initial)/2,y+30);g.dispose();
            }
        };
    }
    static Icon toggle(boolean on){
        return new Icon(){
            public int getIconWidth(){return 42;}
            public int getIconHeight(){return 24;}
            public void paintIcon(Component c,Graphics graphics,int x,int y){
                var g=(Graphics2D)graphics.create();smooth(g);
                g.setColor(on?green:new Color(0xb3bdc7));g.fillRoundRect(x,y,42,24,24,24);
                g.setColor(white);g.fillOval(x+(on?21:3),y+3,18,18);g.dispose();
            }
        };
    }
}
