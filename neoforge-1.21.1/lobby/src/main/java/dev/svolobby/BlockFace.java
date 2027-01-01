package dev.svolobby;
import java.awt.*;
import java.util.*;
import java.util.Map;
import java.io.*;
import java.awt.image.*;
import java.nio.charset.StandardCharsets;
import javax.imageio.ImageIO;
import com.google.gson.*;

// Use the active game resource pack at run time, no font atlas in this mod.
final class BlockFace{
 record CharImg(int w,int h,int shift,int[][] dots){}
 static final Map<Integer,CharImg> glyphs=new HashMap<>();
 static {
  try(var s=HUD.resource("font/include/default.json")){
   var json=JsonParser.parseReader(new InputStreamReader(s,StandardCharsets.UTF_8)).getAsJsonObject();for(var e:json.getAsJsonArray("providers")){
    var row=e.getAsJsonObject();if(!row.has("file"))continue;var letters=row.getAsJsonArray("chars");
    var file=row.get("file").getAsString().replace("minecraft:","").replace(".png","");
    BufferedImage atlas;try(var stream=HUD.resource("textures/"+file+".png")){atlas=ImageIO.read(stream);}int ascent=row.get("ascent").getAsInt(),hh=atlas.getHeight()/letters.size();
    for(int r=0;r<letters.size();r++){int[] l=letters.get(r).getAsString().codePoints().toArray();int ww=atlas.getWidth()/l.length;
     for(int c=0;c<l.length;c++){int ch=l[c];if(ch<33||ch>0x052f&&"—–·⚔⭐⛏🌧🎬".indexOf(ch)<0||glyphs.containsKey(ch))continue;
      int w=0;var dots=new ArrayList<int[]>();for(int y=0;y<hh;y++)for(int x=0;x<ww;x++)if((atlas.getRGB(c*ww+x,r*hh+y)>>>24)>80){dots.add(new int[]{x,y});w=Math.max(w,x+1);}
      glyphs.put(ch,new CharImg(w+1,hh,7-ascent,dots.toArray(int[][]::new)));
     }
    }
   }
   glyphs.put((int)' ',new CharImg(4,8,0,new int[][]{}));

  }catch(Exception e){System.err.println("Lobby font fallback: "+e);}
  glyphs.put((int)'—',new CharImg(9,8,0,new int[][]{{0,3},{1,3},{2,3},{3,3},{4,3},{5,3},{6,3},{7,3}}));
 }
 static boolean fits(String s){
  for(int j=0;j<s.length();){int cp=s.codePointAt(j);if(!glyphs.containsKey(cp))return false;j+=Character.charCount(cp);}
  return true;
 }
 static int len(String s){
  int n=-1;for(int j=0;j<s.length();){int cp=s.codePointAt(j);n+=glyphs.get(cp).w;j+=Character.charCount(cp);}return Math.max(0,n);
 }
 static String ellipsize(String s,int max){
  int room=max-len("...");
  if(room<0)return "";
  int end=0;
  while(end<s.length()){
   int cp=s.codePointAt(end);
   room-=glyphs.get(cp).w;
   if(room<0)break;
   end+=Character.charCount(cp);
  }
  return s.substring(0,end)+"...";
 }
 static void print(Graphics2D g,String name,int x,int cy,int scale,int rgb,int align,boolean shadow){
  int start=x-len(name)*scale*align/2,top=cy-7*scale/2;
  for(int pass=shadow?1:0;pass>=0;pass--){
   int px=start+pass*scale;
   g.setColor(new Color(pass==0?rgb:0x69040505,true));
   for(int j=0;j<name.length();){
    int cp=name.codePointAt(j);j+=Character.charCount(cp);
    var ch=glyphs.get(cp);
    for(int[] dot:ch.dots)g.fillRect(px+scale*dot[0],top+scale*(dot[1]+ch.shift+pass),scale,scale);
    px+=ch.w*scale;
   }
  }
 }
}
