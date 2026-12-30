package dev.svolobby;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.Util;
import org.lwjgl.glfw.GLFW;
import static dev.svolobby.LobbyClient.*;
import static dev.svolobby.Menu.*;

class Panel extends Screen{
 static Surface window;
 final Roster.Scroll lists=new Roster.Scroll();
 final MovingCards moving=new MovingCards();
 int focus=-1,oldX=Integer.MIN_VALUE,oldY=Integer.MIN_VALUE;
 boolean byKeys=false,moved=false;
 final int kind;long opened;
 Panel(int mode){super(Component.literal("SvoCraft"));kind=mode;}
 protected void init(){opened=Util.getMillis();}
 public boolean isPauseScreen(){return false;}
 public void renderBackground(GuiGraphics gg,int x,int y,float t){}
 PanelLayout viewport(){
  var screen=mc.getWindow();
  return PanelLayout.fit(screen.getWidth(),screen.getHeight(),kind,round.teams());
 }
 int panelX(double mx){return viewport().inputX(mx,width);}
 int panelY(double my){return viewport().inputY(my,height);}
 int hover(double mx,double my){return hit(round,kind,panelX(mx),panelY(my));}
 void paint(GuiGraphics g,int hi,boolean keys){
  var area=viewport();
  if(window==null||window.w!=area.width()||window.h!=area.height()){
   if(window!=null)window.release();
   window=new Surface("menu",area.width(),area.height(),false);
  }
  String stamp=area.frameWidth()+"x"+area.frameHeight()+"|"+kind+"|"+hi+"|"+keys+"|"+round.stamp+"|"+artVersion();
  if(kind==VOTE)stamp+="/"+round.pick+"/"+round.seconds()+"/"+java.util.Arrays.hashCode(round.votes());
  if(kind==TEAM)stamp+="/"+java.util.Arrays.hashCode(round.sizes())+"/"+java.util.Arrays.toString(lists.offsets);
  window.upload(stamp,()->new Menu(round,kind,hi,keys,area,lists.snapshot()).pic);
  int previousTexture=RenderSystem.getShaderTexture(0);
  var pose=g.pose();
  pose.pushPose();
  try{
   // GuiGraphics uses GUI units. Cancel that scale for a one-to-one framebuffer blit.
   float pixel=(float)(1./mc.getWindow().getGuiScale());
   pose.scale(pixel,pixel,1);
   window.gui(g,area.left(),area.top(),area.width(),area.height());
   if(kind==VOTE){
    pose.translate(area.originX(),area.originY(),0);
    pose.scale((float)area.scale(),(float)area.scale(),1);
    moving.draw(g,round,hi,Util.getMillis());
   }
  }finally{
   pose.popPose();
   // A hovered card's texture can be deleted by removed() before the next render pass.
   RenderSystem.setShaderTexture(0,previousTexture);
  }
 }
 public void render(GuiGraphics g,int x,int y,float partial){
  g.flush();renderBlurredBackground(partial);
  g.fill(0,0,width,height,0x76101616);
  if(oldX!=Integer.MIN_VALUE&&(x!=oldX||y!=oldY)){byKeys=false;moved=true;}
  oldX=x;oldY=y;
  if(!mc.isWindowActive())lists.release();
  int active=lists.drag>=0?-1:byKeys?focus:moved&&mc.isWindowActive()?hover(x,y):-1;
  paint(g,active,byKeys);
 }
 @Override public void removed(){lists.release();moving.release();super.removed();}
 @Override public boolean mouseScrolled(double x,double y,double horizontal,double vertical){
  if(kind!=TEAM)return super.mouseScrolled(x,y,horizontal,vertical);
  int t=Roster.at(round,panelX(x),panelY(y));
  if(t>=0){lists.wheel(round,t,vertical);byKeys=false;}
  return true;
 }
 @Override public boolean mouseDragged(double x,double y,int button,double dx,double dy){
  if(kind==TEAM&&button==0&&lists.drag>=0){lists.move(round,panelY(y));return true;}
  return super.mouseDragged(x,y,button,dx,dy);
 }
 @Override public boolean mouseReleased(double x,double y,int button){
  if(button==0&&lists.drag>=0){lists.release();return true;}
  return super.mouseReleased(x,y,button);
 }
 public boolean mouseClicked(double mx,double my,int button){
  if(button!=0||Util.getMillis()-opened<125)return true;
  if(kind==TEAM&&lists.press(round,panelX(mx),panelY(my))){byKeys=false;return true;}
  int i=hover(mx,my);if(i<0)return true;
  // A click changes the vote, not the pointer location or the direction of travel.
  moved=kind==VOTE&&i>=0&&i<round.ballot.count;
  byKeys=false;select(i);return true;
 }
 void select(int i){
  if(i==CLOSE){closePanel();return;}
  if(kind!=TEAM)tone(1.13f);
  if(kind==VOTE){
   if(i>=0&&i<round.ballot.count)vote(i);
   else{if(i==WITHDRAW)setReady(false);mc.setScreen(null);}
  }else if(kind==TEAM){
   if(i==AUTO||round.allowed(i)){join(i==AUTO?-1:i);mc.setScreen(null);}
  }
 }
 void closePanel(){mc.setScreen(null);}
 @Override public void onClose(){closePanel();}
 int[] actions(){
  if(kind==VOTE){
   int n=round.ballot.count;int[] list=java.util.Arrays.copyOf(round.ballot.order,n+2);
   list[n]=WITHDRAW;list[n+1]=CLOSE;return list;
  }
  if(kind==TEAM)return java.util.stream.IntStream.of(0,1,2,AUTO,CLOSE).filter(i->i==CLOSE||i==AUTO&&round.teams()==3||round.allowed(i)).toArray();
  return new int[]{CLOSE};
 }
 public boolean keyPressed(int key,int scan,int mods){
  if(kind==TEAM&&(key==GLFW.GLFW_KEY_PAGE_DOWN||key==GLFW.GLFW_KEY_PAGE_UP||key==GLFW.GLFW_KEY_HOME||key==GLFW.GLFW_KEY_END)){
   int hover=oldX==Integer.MIN_VALUE?-1:Roster.at(round,panelX(oldX),panelY(oldY));
   int t=lists.keyboardSide(round,hover);
   if(t>=0){
    int step=Roster.HEIGHT-Roster.STEP;
    lists.set(round,t,key==GLFW.GLFW_KEY_HOME?0:key==GLFW.GLFW_KEY_END?Roster.maxOffset(round,t)
     :lists.offsets[t]+(key==GLFW.GLFW_KEY_PAGE_UP?-step:step));
   }
   return true;
  }
  if(key==GLFW.GLFW_KEY_ENTER||key==GLFW.GLFW_KEY_KP_ENTER||key==GLFW.GLFW_KEY_SPACE){
   if(byKeys&&focus>=0&&Util.getMillis()-opened>130)select(focus);
   return true;
  }
  if(key==GLFW.GLFW_KEY_TAB||key==GLFW.GLFW_KEY_DOWN||key==GLFW.GLFW_KEY_UP||key==GLFW.GLFW_KEY_LEFT||key==GLFW.GLFW_KEY_RIGHT){
   int[] set=actions();int step=key==GLFW.GLFW_KEY_UP||key==GLFW.GLFW_KEY_LEFT||key==GLFW.GLFW_KEY_TAB&&hasShiftDown()?-1:1;
   int p=step<0?0:-1;
   for(int a=0;a<set.length;a++)if(byKeys&&set[a]==focus)p=a;
   if(kind==VOTE&&byKeys&&focus>=0&&focus<round.ballot.count&&(key==GLFW.GLFW_KEY_UP||key==GLFW.GLFW_KEY_DOWN)){
    focus=round.ballot.vertical(focus,key==GLFW.GLFW_KEY_DOWN,CLOSE,WITHDRAW);
   }else if(kind==VOTE&&byKeys&&focus==WITHDRAW&&key==GLFW.GLFW_KEY_UP)focus=round.ballot.order[round.ballot.count-1];
   else focus=set[Math.floorMod(p+step,set.length)];
   byKeys=true;return true;
  }
  return super.keyPressed(key,scan,mods);
 }
}
