package dev.svolobby;
import java.awt.*;
import java.util.*;
import java.awt.image.*;
import java.io.*;
import javax.imageio.ImageIO;
import static java.lang.Math.*;
class Boards extends HUD{
 static final BufferedImage EMPTY=new BufferedImage(16,9,BufferedImage.TYPE_INT_RGB);
 static final int PAPER=0xFF19191c,GRAPHITE=0xff121212,SOFT=0xFF232326,DIVIDER=0x18FFFFFF;
 Boards(){super(1200,600);}
 Boards(BufferedImage b){super(b);}
 Boards(int w,int h){super(w,h);}
 void crop(BufferedImage b,int x,int y,int w,int h){
  double m=max(1.*w/b.getWidth(),1.*h/b.getHeight());
  int W=(int)ceil(m*b.getWidth()),H=(int)ceil(m*b.getHeight());
  g.setClip(x,y,w,h);image(b,x+(w-W)/2,y+(h-H)/2,W,H,true);g.setClip(null);
 }
 static String people(int n){int z=n%10;return n+" "+(n%100>=11&&n%100<=14?"игроков":z==1?"игрок":z>1&&z<5?"игрока":"игроков");}
}
