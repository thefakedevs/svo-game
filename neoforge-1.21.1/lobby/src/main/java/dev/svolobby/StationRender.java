package dev.svolobby;
import static dev.svolobby.LobbyClient.*;
import static dev.svolobby.ScreenShape.*;
import com.mojang.blaze3d.vertex.*;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexFormat.Mode;
import net.minecraft.client.renderer.*;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

final class StationRender {
 static final Surface display=new Surface("billboard",1200,600);
 static final Surface saver=new Surface("screen-mark",Standby.SW,Standby.SH);
 static final Surface video=new Surface("screen-clip",ScreenProgram.VIDEO_W,ScreenProgram.VIDEO_H);
 static java.awt.image.BufferedImage videoPixels;
 // All model parts use the same local axes. +Z points toward the viewer.
 static float ox,oy,oz,scale;
 static int fx,fz;
 static void orient(Station.Anchor anchor,Vec3 eye){
  var center=anchor.center().subtract(eye);
  fx=anchor.direction().getStepX();fz=anchor.direction().getStepZ();
  float shift=-.5f;
  float side=ScreenShape.offset(station().width());
  scale=ScreenShape.scale(station().width());
  ox=(float)center.x+fx*shift+fz*side;oy=(float)center.y;oz=(float)center.z+fz*shift-fx*side;
 }
 static VertexConsumer point(BufferBuilder b,float x,float y,float z){
  return b.addVertex(ox+x*scale*fz+z*fx,oy+y*scale,oz+z*fz-x*scale*fx);
 }
 static void v(BufferBuilder b,float x,float y,float z,float u,float w,int color){
  point(b,x,y,z).setUv(u,w).setColor(color);
 }
 static void rim(BufferBuilder b,float x,float y,float X,float Y){
  float z=FRONT-BACK;
  point(b,x,y,z).setColor(0xff141519);point(b,X,y,z).setColor(0xff141519);
  point(b,X,Y,z).setColor(0xff141519);point(b,x,Y,z).setColor(0xff141519);
 }
 static void drawCase(){
  // Leave the entire display aperture open. No case polygon sits behind the pixels.
  RenderSystem.setShader(GameRenderer::getPositionColorShader);
  var b=Tesselator.getInstance().begin(Mode.QUADS,DefaultVertexFormat.POSITION_COLOR);
  float h=TOP-BOTTOM,z=FRONT-BACK;
  int side=0xff0c0d10,top=0xff1a1b20,under=0xff08080a;
  rim(b,LEFT,0,RIGHT,V0-BOTTOM);rim(b,LEFT,V1-BOTTOM,RIGHT,h);
  rim(b,LEFT,V0-BOTTOM,U0,V1-BOTTOM);rim(b,U1,V0-BOTTOM,RIGHT,V1-BOTTOM);
  point(b,RIGHT,0,0).setColor(side);point(b,LEFT,0,0).setColor(side);
  point(b,LEFT,h,0).setColor(side);point(b,RIGHT,h,0).setColor(side);
  for(int x:new int[]{LEFT,RIGHT}){
   float a=x==LEFT?0:z,c=z-a;
   point(b,x,0,a).setColor(side);point(b,x,0,c).setColor(side);
   point(b,x,h,c).setColor(side);point(b,x,h,a).setColor(side);
  }
  point(b,LEFT,h,z).setColor(top);point(b,RIGHT,h,z).setColor(top);
  point(b,RIGHT,h,0).setColor(top);point(b,LEFT,h,0).setColor(top);
  point(b,LEFT,0,0).setColor(under);point(b,RIGHT,0,0).setColor(under);
  point(b,RIGHT,0,z).setColor(under);point(b,LEFT,0,z).setColor(under);
  BufferUploader.drawWithShader(b.buildOrThrow());
 }
 static String boardKey(){
  return round.stamp+"/"+round.seconds()+"/"+artVersion();
 }
 static void release(){
  display.release();saver.release();video.release();RadioRenderer.release();videoPixels=null;
 }
 static void screenLayer(Surface surface,float left,float top,float plane,float x,float y,float width,float height,int tint){
  float l=left+x*WIDTH/Standby.W,r=l+width*WIDTH/Standby.W;
  float u=top-y*HEIGHT/Standby.H,d=u-height*HEIGHT/Standby.H,front=plane;
  RenderSystem.setShaderTexture(0,surface.id);
  var b=Tesselator.getInstance().begin(Mode.QUADS,DefaultVertexFormat.POSITION_TEX_COLOR);
  v(b,l,d,front,0,1,tint);v(b,r,d,front,1,1,tint);v(b,r,u,front,1,0,tint);v(b,l,u,front,0,0,tint);
  BufferUploader.drawWithShader(b.buildOrThrow());
 }
 static void draw(RenderLevelStageEvent e){
  if(e.getStage()==RenderLevelStageEvent.Stage.AFTER_ENTITIES){
   if(!valid())return;
   var desk=station().radio();
   double range=layout.distance();
   if(desk!=null && desk.center().distanceToSqr(e.getCamera().getPosition())<=range*range)
    RadioRenderer.draw(e,desk,round);
   return;
  }
  if(e.getStage()!=RenderLevelStageEvent.Stage.AFTER_WEATHER||!valid())return;
  Vec3 pos=e.getCamera().getPosition();
  var panel=station().screen();
  double range=layout.distance();
  if(panel==null||panel.center().distanceToSqr(pos)>range*range)return;
  boolean idle=Standby.active(round);
  if(idle){
   int seconds=Standby.clock(round);
   display.upload(boardKey()+"/"+seconds,()->Standby.still(round,seconds));
  }else display.upload(boardKey(),()->{var img=new Broadcast(round);img.display();return img.pic;});
  RenderSystem.enableDepthTest();RenderSystem.depthMask(true);RenderSystem.enableCull();
  RenderSystem.setShaderColor(1,1,1,1);
  orient(panel,pos);
  drawCase();
  RenderSystem.setShader(GameRenderer::getPositionTexColorShader);
  RenderSystem.setShaderTexture(0,display.id);
  var board=Tesselator.getInstance().begin(Mode.QUADS,DefaultVertexFormat.POSITION_TEX_COLOR);
  float l=U0,u=V1-BOTTOM,r=U1,d=V0-BOTTOM,front=FRONT-BACK;
  v(board,l,d,front,0,1,-1);v(board,r,d,front,1,1,-1);v(board,r,u,front,1,0,-1);v(board,l,u,front,0,0,-1);
  // Composite both idle layers against the world depth, without competing with each other.
  if(idle)RenderSystem.depthMask(false);
  try{BufferUploader.drawWithShader(board.buildOrThrow());}
  finally{if(idle)RenderSystem.depthMask(true);}
  if(idle){
   long ms=round.screenTime();
   var clip=Standby.program.frame(ms);
   if(clip!=null){
    video.upload(clip.key()+"/"+clip.index(),()->{
     if(videoPixels==null)videoPixels=new java.awt.image.BufferedImage(video.w,video.h,java.awt.image.BufferedImage.TYPE_INT_ARGB);
     var graph=videoPixels.createGraphics();graph.drawImage(clip.image(),0,0,null);graph.dispose();return videoPixels;
    });
    screenLayer(video,l,u,front,0,0,Standby.W,Standby.AIR,-1);
   }else{
    saver.upload(Standby.program.text,Standby::logo);
    var mark=Standby.pose(ms);
    RenderSystem.enableBlend();RenderSystem.defaultBlendFunc();
    screenLayer(saver,l,u,front,mark.x(),mark.y(),Standby.SW,Standby.SH,mark.tint());
    RenderSystem.disableBlend();
   }
  }
 }
}
