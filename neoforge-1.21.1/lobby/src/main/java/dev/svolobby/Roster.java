package dev.svolobby;

import java.util.List;

// Independent scrolling columns. All coordinates are in the same 1920x1080 space as Menu.
final class Roster {
 static final int W=448, STEP=35, GAP=12, PAD=13, LEFT=25, NICK=59;
 static final int TOP=Menu.TC+82+PAD, HEIGHT=Menu.BTN-TOP-PAD;
 static final int TRACK=W-10, THUMB=68;
 static final int LABEL_SCALE=2, NAME_SCALE=3;
 static int height(List<SquadList.Group> groups){
  int lines=0;
  for(var group:groups)lines+=1+group.members().size();
  return lines*STEP+Math.max(0,groups.size()-1)*GAP;
 }
 static int maxOffset(List<SquadList.Group> groups){return Math.max(0,height(groups)-HEIGHT);}
 static int maxOffset(Round r,int side){
  return side>=0&&side<r.teams()?maxOffset(r.groups(side)):0;
 }
 static int at(Round r,int x,int y){
  if(y<Menu.TC+82||y>=Menu.BTN)return -1;
  for(int s=0;s<r.teams();s++){
   int left=Menu.teamX(r,s);
   if(x>=left&&x<left+W)return s;
  }
  return -1;
 }
 static int position(int offset,int limit){
  return limit<=0?0:Math.round((HEIGHT-THUMB)*Math.clamp(offset,0,limit)/(float)limit);
 }
 static int offsetAt(double top,int limit){
  return (int)Math.round(Math.clamp(top/(HEIGHT-THUMB),0,1)*limit);
 }
 static final class Scroll {
  final int[] offsets=new int[3];
  int active=-1,drag=-1;
  double grab,delta;
  int[] snapshot(){return offsets.clone();}
  void set(Round r,int team,int offset){
   if(team<0||team>=r.teams())return;
   active=team;
   offsets[team]=Math.clamp(offset,0,maxOffset(r,team));
  }
  void wheel(Round r,int team,double ticks){
   if(team<0||team>=r.teams())return;
   if(active!=team)delta=0;
   delta-=ticks*STEP*1.25;
   int n=(int)delta;delta-=n;
   set(r,team,offsets[team]+n);
  }
  int keyboardSide(Round r,int hover){
   if(hover>=0)return hover;
   if(active>=0&&active<r.teams())return active;
   for(int t=0;t<r.teams();t++)if(maxOffset(r,t)>0)return t;
   return -1;
  }
  boolean press(Round r,int x,int y){
   int t=at(r,x,y),max=maxOffset(r,t);
   if(max<=0||x<Menu.teamX(r,t)+W-19||y<TOP||y>=TOP+HEIGHT)return false;
   int pos=position(offsets[t],max);
   grab=y-TOP-pos;
   if(grab<0||grab>=THUMB)grab=THUMB*.5;
   drag=t;move(r,y);return true;
  }
  void move(Round r,int y){
   if(drag>=0)set(r,drag,offsetAt(y-TOP-grab,maxOffset(r,drag)));
  }
  void release(){drag=-1;}
 }

 static void draw(Menu menu,int x,int color,List<SquadList.Group> groups,int offset){
  var g=menu.g;
  var clip=g.getClip();
  try{
   g.clipRect(x,TOP,W,HEIGHT);
   int y=TOP-offset+STEP/2;
   int titleK=menu.pixelScale(LABEL_SCALE),nickK=menu.pixelScale(NAME_SCALE);
   int right=x+W-LEFT;
   for(var group:groups){
    if(y>=TOP+HEIGHT+STEP/2)break;
    if(y>=TOP-STEP/2){
     int tint=group.squad()==null?Tactical.FOG:color;
     String title=group.label();
     int divider=x+LEFT+widthOf(menu,title,titleK)+16;
     word(menu,title,x+LEFT,y,titleK,tint,0,W-2*LEFT);
     if(right-divider>44)menu.rect(divider,y,right-divider-32,2,0x33b4c6c6);
     if(right-divider>=26)word(menu,Integer.toString(group.members().size()),right,y,titleK,tint,2,32);
    }
    y+=STEP;
    for(var player:group.members()){
     if(y>=TOP+HEIGHT+STEP/2)return;
     if(y>=TOP-STEP/2){
      var badge=player.badge();
      if(badge!=null)word(menu,badge.symbol(),x+LEFT+12,y,nickK,badge.argb(),1,30);
      word(menu,player.nick(),x+NICK,y,nickK,0xffdbe3e3,0,W-LEFT-NICK);
     }
     y+=STEP;
    }
    y+=GAP;
   }
  }finally{g.setClip(clip);}
 }
 static int widthOf(Menu menu,String s,int k){
  double scale=menu.g.getTransform().getScaleX();
  return BlockFace.fits(s)?(int)Math.ceil(BlockFace.len(s)*k/scale):menu.measure(s,(int)Math.round(k*8/scale),500);
 }
 static void word(Menu menu,String s,int x,int y,int k,int tint,int align,int max){
  if(BlockFace.fits(s))menu.blockText(s,x,y,k,tint,align,max);
  else menu.vectorText(s,x,y,(int)Math.round(k*8/menu.g.getTransform().getScaleX()),tint,align,500,max);
 }
}
