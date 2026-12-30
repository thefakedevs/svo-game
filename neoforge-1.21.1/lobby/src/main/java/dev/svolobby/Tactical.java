package dev.svolobby;
import java.awt.*;
import java.awt.geom.*;
import java.awt.image.*;
import java.util.Locale;
import static java.lang.Math.*;
class Tactical extends Boards{
 static final int PLATE=0xf1151c1d,INK=0xf20b1012,RAIL=0xff252d2f,LINE=0x44c6d6c9,FOG=0xffa4b1b2,
   TEXT=0xffe6eceb,AMBER=0xffffbb58,SEA=0xff9ed5bd, SOFTWHITE=0xffc7d0cf;
 static final int[] unit={0xff80b8eb,0xffed887e,0xffa0cf86};
 boolean pixels,mixed;
 Tactical(){super();prepareCanvas();}
 Tactical(int w,int h){super(w,h);}
 int condensed(String title,int x,int y,int size,int c){
  var tx=g.getTransform();g.translate(x,y);g.scale(.83,1);
  String value=title.toUpperCase(Locale.ROOT);
  var f=font(size,800,false).deriveFont(java.util.Map.of(java.awt.font.TextAttribute.TRACKING,.026f));
  color(c);g.setFont(f);g.drawString(value,0f,size*.36f);
  int width=(int)ceil(f.getStringBounds(value,g.getFontRenderContext()).getWidth()*.83);g.setTransform(tx);return width;
 }
 void ally(int x,int y){
  var t=g.getTransform();g.translate(x,y-15);g.scale(1.25,1.25);
  color(TEXT);g.fillPolygon(new int[]{0,20,4,0},new int[]{0,0,24,24},4);
  g.fillPolygon(new int[]{36,40,40,20},new int[]{0,0,24,24},4);
  color(GOLD);g.fillPolygon(new int[]{24,32,16,8},new int[]{0,0,24,24},4);
  g.setTransform(t);
 }


 // Rasterize each Minecraft glyph on the physical pixel grid, including scrolled text.
 int pixelScale(double units){return max(1,(int)round(units*g.getTransform().getScaleX()));}
 void blockText(String s,int x,int y,int k,int c,int align,int bound){
  var tx=g.getTransform();
  double scale=tx.getScaleX();
  boolean shadow=(c&255)>64;
  if(bound>0){
   int space=(int)floor(bound*scale);
   int wide=BlockFace.len(s)+(shadow?1:0);
   int minK=min(k,pixelScale(1.6));
   if(wide>0)k=min(k,max(minK,space/wide));
   if(wide*k>space)s=BlockFace.ellipsize(s,space/k-(shadow?1:0));
  }
  var layer=(Graphics2D)g.create();
  try{
   layer.setTransform(new AffineTransform());
   layer.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_OFF);
   BlockFace.print(layer,s,(int)round(x*scale+tx.getTranslateX()),(int)round(y*scale+tx.getTranslateY()),k,c,align,shadow);
  }finally{layer.dispose();}
 }
 void vectorText(String s,int x,int y,int sz,int c,int align,int weight,int bound){
  while(bound>0&&measure(s,sz,weight)>bound&&sz>14)sz--;
  string(s,x,y,sz,weight,c,align,false);
 }
 void ui(String s,int x,int y,int sz,int c,int align,int weight,int bound){
  boolean compact=mixed&&s.matches("[0-9 :/]+|[A-Za-z0-9_]+");
  if((pixels||compact)&&BlockFace.fits(s)){
   blockText(s,x,y,pixelScale(sz*.1),c,align,bound);
  }else vectorText(s,x,y,sz,c,align,weight,bound);
 }
 void mapName(String title,int x,int y,int sz,int c,int bound){
  if(BlockFace.fits(title))blockText(title,x,y,pixelScale(sz*.1),c,0,bound);
  else vectorText(title,x,y,sz,c,0,600,bound);
 }
 void brand(int x,int y,int height){
  var was=g.getComposite();
  g.setComposite(AlphaComposite.SrcOver.derive(.59f));logo(x,y-height/2,height);g.setComposite(was);
 }
 void glyph(int cx,int cy,int size,int tint,String... rows){
  // Snap shared icon edges once, so adjacent rows never blend with the panel in between.
  var tx=g.getTransform();
  double extent=size*tx.getScaleX(),e=extent/rows.length;
  int ox=(int)round(tx.getTranslateX()+cx*tx.getScaleX()-extent/2);
  int oy=(int)round(tx.getTranslateY()+cy*tx.getScaleY()-extent/2);
  g.setTransform(new AffineTransform());
  for(int j=0;j<rows.length;j++){
   String row=rows[j];
   for(int a=0;a<row.length();a++)if(row.charAt(a)=='#'){
    int b=a;while(b+1<row.length()&&row.charAt(b+1)=='#')b++;
    int x=(int)round(e*a),y=(int)round(e*j);
    rect(ox+x,oy+y,(int)round(e*(b+1))-x,(int)round(e*(j+1))-y,tint);a=b;
   }
  }
  g.setTransform(tx);
 }
 static final String[] TARGET={".....#.....","..#######..",".##..#..##.",".#.......#.",".#..###..#.","###.###.###",".#..###..#.",".#.......#.",".##..#..##.","..#######..",".....#....."};
 static final String[] FLAG={".##........",".######....",".##########",".##########",".##########",".##..######",".##.....###",".##........",".##........",".##........",".##........"};
 static final String[] MARK={".........",".......##","......###",".....###.","##..###..","######...",".####....","..##.....","........."};
 static final String[] PERSON={"..###..","..###..","..###..",".......",".#####.","#######","#######"};
 static final String[] LOCK={"..#####..",".##...##.",".##...##.",".##...##.","#########","####.####","####.####","#########","#########"};
 void modeIcon(String mode,int x,int cy,int size,int c){glyph(x,cy,size,c,"CTF".equals(mode)?FLAG:TARGET);}
 BufferedImage view(String id){
  var art=LobbyClient.picture(id);
  return art!=null?art.still():EMPTY;
 }
 void bevel(int x,int y,int w,int h,int fill,boolean hot){
  rect(x,y,w,h,fill);int k=pixels?3:2;
  if(pixels||mixed||hot){
   rect(x,y,w,k,0x33ffffff);rect(x,y,k,h,0x1fffffff);
   rect(x,y+h-k,w,k,0x56040809);rect(x+w-k,y,k,h,0x31040809);
  }
 }
 static int wallGap(boolean wall){return wall?30:34;}
 void choice(Round r,int id,int votes,int x,int y,int w,int h,boolean hot,boolean mine,boolean wall,boolean lead){
  int bar=wall?60:68,icon=wall?32:34;
  int ink=mine?0xff171911:TEXT;
  int top=mine?0xffebad54:hot?0xff3d494b:0xfc1b2527;
  int bx=mine?0xff383126:lead?0xff32463f:0xff0a1012;
  int cx=x+bar/2,cy=y+bar/2;
  var option=r.ballot.options[id];
  crop(view(option.id()),x,y+bar,w,h-bar);
  // Both panels share the exact same pixel seam. Only the outer selection has a border.
  var tx=g.getTransform();
  int left=(int)round(tx.getTranslateX()+x*tx.getScaleX());
  int seam=(int)round(tx.getTranslateX()+(x+bar)*tx.getScaleX());
  int right=(int)round(tx.getTranslateX()+(x+w)*tx.getScaleX());
  int first=(int)round(tx.getTranslateY()+y*tx.getScaleY());
  int bottom=(int)round(tx.getTranslateY()+(y+bar)*tx.getScaleY());
  g.setTransform(new AffineTransform());
  rect(left,first,seam-left,bottom-first,bx);
  rect(seam,first,right-seam,bottom-first,top);
  g.setTransform(tx);
  ui(""+votes,cx,cy,wall?36:37,mine?AMBER:lead?SEA:TEXT,1,600,bar-6);
  int gx=x+bar+wallGap(wall);
  modeIcon(option.mode(),gx,cy,icon,mine?ink:0xffbcc8c6);
  int textX=gx+icon/2+14;
  mapName(r.ballot.name(id),textX,cy,wall?29:31,ink,x+w-textX-56);
  if(mine||hot||lead)outline(x,y,w,h,mine?AMBER:lead?SEA:TEXT,mine?5:3);
  if(mine)glyph(x+w-34,cy,27,ink,MARK);
  else if(hot){rect(x+w-45,cy-2,24,4,TEXT);rect(x+w-35,cy-12,4,24,TEXT);}
 }

}
