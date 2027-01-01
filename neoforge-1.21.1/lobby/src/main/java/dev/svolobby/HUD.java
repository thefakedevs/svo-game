package dev.svolobby;
import java.awt.*;
import java.util.*;
import java.util.Map;
import java.awt.image.*;
import java.awt.geom.*;
import javax.imageio.ImageIO;
import java.io.*;
import java.util.regex.*;
import java.nio.file.*;
class HUD {
 static InputStream resource(String name)throws IOException{return LobbyAssets.Source.current.open("minecraft",name);}
 static InputStream own(String name)throws IOException{return LobbyAssets.Source.current.open("svolobby",name);}

 static final int LIGHT=0xFFf2f2f3,GRAY=0xFFaaaab1,SHADOW=0xFF121212,BACK=0xF519191c,
 GOLD=0xFFF7A41D,MONEY=0xFF70dca9,RED=0xFFFF8E8E,GREEN=0xFF86DB9C,BLUE=0xFF8EB6FF,
 BLACK=0xFF121212,EDGE=0x18ffffff;
 static final int[] side={BLUE,RED,GREEN};
 static String[] logoPath;
 static int[] logoX={0,56,56,56,104,188,274,352,434,524,600};
 static final Font[] faces=new Font[4];
 static {
  try{
   for(int a=0;a<4;a++)try(var in=own("inter"+(500+100*a)+".ttf")){
    faces[a]=Font.createFont(Font.TRUETYPE_FONT,in);
   }
   String str;try(var stream=own("brand.svg")){str=new String(stream.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);}
   var match=Pattern.compile(" d=\"([^\"]+)\"").matcher(str);var l=new ArrayList<String>();while(match.find())l.add(match.group(1));logoPath=l.toArray(String[]::new);
  }catch(Exception e){throw new RuntimeException(e);}
 }
 BufferedImage pic;
 Graphics2D g;
 int w,h;
 HUD(int w,int h){this(new BufferedImage(w,h,BufferedImage.TYPE_INT_ARGB));}
 HUD(BufferedImage b){pic=b;w=pic.getWidth();h=pic.getHeight();g=pic.createGraphics();g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);}
 void color(int c){g.setColor(new Color(c,true));}
 void rect(int x,int y,int w,int h,int color){color(color);g.fillRect(x,y,w,h);}
 void outline(int x,int y,int w,int h,int c,int s){rect(x,y,w,s,c);rect(x,y+h-s,w,s,c);rect(x,y+s,s,h-2*s,c);rect(x+w-s,y+s,s,h-2*s,c);}

 void prepareCanvas(){
  g.setRenderingHint(RenderingHints.KEY_RENDERING,RenderingHints.VALUE_RENDER_QUALITY);
  g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
  g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
  g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS,RenderingHints.VALUE_FRACTIONALMETRICS_ON);
 }
 Font font(int size,int wt,boolean tracked){
  var f=faces[wt/100-5].deriveFont((float)size);
  if(tracked)f=f.deriveFont(Map.of(java.awt.font.TextAttribute.TRACKING,.072f));
  return f;
 }
 int measure(String val,int sz,int wt){return (int)Math.ceil(font(sz,wt,false).getStringBounds(val,g.getFontRenderContext()).getWidth());}
 void text(String v,int x,int cy,int sz,int wt,int col){string(v,x,cy,sz,wt,col,0,false);}
 void middle(String v,int x,int cy,int sz,int wt,int col){string(v,x,cy,sz,wt,col,1,false);}
 void end(String v,int x,int cy,int sz,int wt,int col){string(v,x,cy,sz,wt,col,2,false);}
 void cap(String s,int x,int cy,int sz,int c){string(s.toUpperCase(Locale.ROOT),x,cy,sz,700,c,0,true);}
 void capMid(String s,int x,int cy,int sz,int c){string(s.toUpperCase(Locale.ROOT),x,cy,sz,700,c,1,true);}
 void string(String t,int x,int cy,int sz,int wt,int col,int align,boolean tracked){
  var f=font(sz,wt,tracked);g.setFont(f);color(col);
  float xx=(float)(x-f.getStringBounds(t,g.getFontRenderContext()).getWidth()*.5*align);
  g.drawString(t,xx,cy+sz*.354f);
 }
 void stroke(float s,int c){g.setStroke(new BasicStroke(s,BasicStroke.CAP_ROUND,BasicStroke.JOIN_ROUND));color(c);}
 void check(int x,int y,int c){stroke(3.2f,c);g.drawPolyline(new int[]{x-8,x-2,x+10},new int[]{y,y+6,y-7},3);}
 void padlock(int x,int y,int c){
  stroke(2.2f,c);g.drawRoundRect(x-9,y-2,18,14,3,3);
  g.draw(new Arc2D.Float(x-6,y-11,12,16,0,180,Arc2D.OPEN));g.drawLine(x-6,y-3,x-6,y-2);g.drawLine(x+6,y-3,x+6,y-2);g.drawLine(x,y+4,x,y+6);
 }
 void darken(int x,int y,int w,int h,int a,int b){
  g.setPaint(new GradientPaint(x,y,new Color(a,true),x,y+h,new Color(b,true)));
  g.fillRect(x,y,w,h);
 }
  void logo(int x,int y,int h){
  AffineTransform t=g.getTransform();g.translate(x,y);g.scale(h/96.,h/96.);
  g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
  for(int j=0;j<logoPath.length;j++){
   var m=Pattern.compile("[MHLVZ]|\\d+").matcher(logoPath[j]);var path=new Path2D.Double(Path2D.WIND_EVEN_ODD);
   int pos=logoX[j],a=0,b=0;
   while(m.find()){String op=m.group();if(op.equals("Z")){path.closePath();continue;}
    if(!op.equals("V")){m.find();a=Integer.parseInt(m.group());}
    if(!op.equals("H")){m.find();b=Integer.parseInt(m.group());}
    if(op.equals("M"))path.moveTo(pos+a,b);else path.lineTo(pos+a,b);
   }
   color(j==2?0xFFF7A41D:0xffecefe9);g.fill(path);
  }
  g.setTransform(t);g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
 }
 void image(BufferedImage b,int x,int y,int w,int h,boolean smooth){if(b==null)return;g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,smooth?RenderingHints.VALUE_INTERPOLATION_BILINEAR:RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);g.drawImage(b,x,y,w,h,null);}

}
