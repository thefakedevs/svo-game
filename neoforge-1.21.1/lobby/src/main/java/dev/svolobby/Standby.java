package dev.svolobby;

import java.awt.*;
import java.awt.image.BufferedImage;


import static dev.svolobby.Round.Step.*;

// The clock and counter are independent of the media. In-game the sprite is a
// separate quad, so its movement does not re-upload the entire 1200x600 display.
final class Standby {
 static final int W=1200,H=600,AIR=510,SW=214,SH=102,BLACK=0xff040608;
 static final int[] PALETTE={0xffffb552,0xff6ed1fc,0xff99ec91,0xffff8279,0xffc7a2ff,0xffffe578};
 static ScreenProgram program;
 static BufferedImage mark;
 static void use(ScreenProgram next){
  if(program!=null)program.close();
  program=next;
  mark=null;
 }
 static BufferedImage logo(){if(mark==null)mark=logo(program.text);return mark;}
 record Pose(float x,float y,int tint){}
 static boolean active(Round r){return r.phase==GATHER||r.phase==CLOSED||r.phase==UNAVAILABLE;}
 static int clock(Round r){return !r.state.publicGamesEnabled()?r.openingSeconds():-1;}
 static Pose pose(long ms){
  double a=(136+ms*.186)/(W-SW),b=(71+ms*.112)/(AIR-SH);
  int turns=(int)(Math.floor(a)+Math.floor(b));
  return new Pose((float)((1-Math.abs(a%2-1))*(W-SW)),(float)((1-Math.abs(b%2-1))*(AIR-SH)),PALETTE[turns%PALETTE.length]);
 }
 static BufferedImage logo(String label){
  if(!BlockFace.fits(label))label="SVO";
  int k=Math.clamp(181/Math.max(1,BlockFace.len(label)),3,10);
  var image=new BufferedImage(SW,SH,BufferedImage.TYPE_INT_ARGB);
  var g=image.createGraphics();
  var transform=g.getTransform();
  g.translate(7,0);g.shear(-.18,0);
  for(int i=-2;i<=2;i++)BlockFace.print(g,label,SW/2+i,40,k,0xffffffff,1,false);
  g.setTransform(transform);
  // A small stepped disc, using the same chunky pixels as the wordmark.
  g.setColor(Color.WHITE);
  for(int i=-2;i<=2;i++){
   int half=new int[]{62,83,92,83,62}[i+2];
   g.fillRect(SW/2-half,88+i*4,2*half,4);
  }
  g.setComposite(AlphaComposite.Clear);g.fillRect(SW/2-24,87,48,6);g.dispose();
  return image;
 }
 static void base(Tactical panel,Round r,int seconds){
  panel.rect(0,0,W,H,BLACK);
  panel.rect(0,AIR,W,H-AIR,0xff0c1114);
  int cy=(H+AIR)/2;
  if(!r.state.publicGamesEnabled()&&seconds<0){
   panel.ui("Набор закрыт",W/2,cy,32,Tactical.SOFTWHITE,1,500,W-80);
  }else if(!r.state.publicGamesEnabled()){
   String time=ScreenProgram.countdown(Math.max(0,seconds));
   int title=panel.pixels?BlockFace.len("До открытия")*3:panel.measure("До открытия",32,500);
   int digits=panel.pixels||panel.mixed?BlockFace.len(time)*4:panel.measure(time,41,600);
   int split=W/2+(title-digits)/2;
   panel.ui("До открытия",split-16,cy,32,Tactical.SOFTWHITE,2,500,291);
   panel.ui(time,split+16,cy,41,Tactical.AMBER,0,600,270);
  }else{
   String[] words={"Игроков готово",Integer.toString(r.totalReady()),"из",Integer.toString(r.minimum)};
   int[] gaps={0,22,14,14},widths=new int[words.length];
   int width=0;
   for(int i=0;i<words.length;i++){
    boolean number=i%2==1;
    widths[i]=panel.pixels||panel.mixed&&number
      ?BlockFace.len(words[i])*(number?4:3)
      :panel.measure(words[i],number?41:32,number?600:500);
    width+=gaps[i]+widths[i];
   }
   int x=(W-width)/2;
   for(int i=0;i<words.length;i++){
    boolean number=i%2==1;
    x+=gaps[i];
    panel.ui(words[i],x,cy,number?41:32,number?Tactical.TEXT:Tactical.SOFTWHITE,0,number?600:500,0);
    x+=widths[i];
   }
  }
 }
 static BufferedImage still(Round r,int seconds){
  var panel=new Tactical();panel.pixels=r.style==1;panel.mixed=r.style==2;
  base(panel,r,seconds);
  panel.g.dispose();return panel.pic;
 }
}
