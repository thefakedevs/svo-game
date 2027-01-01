package dev.svolobby;
import java.util.Arrays;
class Menu extends Tactical {
 static final int VOTE=1, TEAM=2;
 static final int CLOSE=12,WITHDRAW=20,AUTO=3;
 static final int HOVER=0x13ffffff;
 static final int GAP=16,CARD=406,HIGH=309,SPACE=GAP+CARD,SPAN=3*CARD+2*GAP;
 static final int VX=(1920-SPAN)/2,VE=1920-VX,VY=79,TOP=VY+146,SECOND=TOP+371,FOOT=SECOND+HIGH+13;
 static final int WITHDRAW_W=316,WITHDRAW_X=VE-WITHDRAW_W-15;
 static final int TEAM_CARD=Roster.W;
 static final int TY=84,TC=TY+99,BTN=TC+621,TAIL=BTN+88;
 final Round r;
 final int hover;
 final boolean keyboard;
 final int[] offsets;
 Menu(Round a,int k,int hi,boolean keys,PanelLayout area,int[] offsets){
  super(area.width(),area.height());
  this.offsets=offsets;
  g.translate(area.originX()-area.left(),area.originY()-area.top());
  g.scale(area.scale(),area.scale());
  w=1920;h=1080;prepareCanvas();
  r=a;hover=hi;keyboard=keys;pixels=true;
  switch(k){case VOTE->vote();case TEAM->teams();}
  g.dispose();
 }
 static boolean contains(int x,int y,int a,int b,int w,int h){return x>=a&&x<a+w&&y>=b&&y<b+h;}
 static int cardX(Round r,int id){return r.ballot.x(960,id,CARD,GAP);}
 static int cardH(Round r){return r.ballot.grouped?HIGH:355;}
 static int cardY(Round r,int id){
  if(r.ballot.single())return (143+FOOT-cardH(r))/2;
  if(!r.ballot.grouped)return 179+r.ballot.row(id)*371;
  return r.ballot.row(id)==0?TOP:SECOND;
 }
 static int teamWidth(Round r){return (TEAM_CARD+GAP)*r.teams()-GAP;}
 static int left(Round r){return (1920-teamWidth(r))/2;}
 static int endX(Round r){return 1920-left(r);}
 static int teamX(Round r,int id){return left(r)+(TEAM_CARD+GAP)*id;}
 static int centerX(Round r,int id){return teamX(r,id)+TEAM_CARD/2;}
 static int hit(Round r,int mode,int x,int y){
  if(mode==VOTE){
   if(contains(x,y,VE-68,VY+16,52,52))return CLOSE;
   for(int id:r.ballot.order)if(contains(x,y,cardX(r,id),cardY(r,id),CARD,cardH(r)))return id;
   if(contains(x,y,WITHDRAW_X,FOOT+9,WITHDRAW_W,59))return WITHDRAW;
  }else if(mode==TEAM){
   if(contains(x,y,endX(r)-68,TY+16,52,52))return CLOSE;
   for(int i=0;i<r.teams();i++)if(contains(x,y,teamX(r,i),BTN,TEAM_CARD,70))return r.allowed(i)?i:-1;
   if(r.teams()==3&&contains(x,y,endX(r)-370,TAIL+9,354,62))return AUTO;
  }
  return -1;
 }
 void panel(int x,int y,int ww,int hh){
  rect(x,y,ww,hh,PLATE);rect(x,y,ww,96,INK);outline(x,y,ww,hh,LINE,2);
 }
 void close(int x,int y){
  boolean hot=hover==CLOSE;
  if(hot)rect(x,y,52,52,HOVER);
  stroke(2.7f,hot?GOLD:0xffb7c1bb);
  g.drawLine(x+15,y+15,x+37,y+37);g.drawLine(x+37,y+15,x+15,y+37);
 }
 void head(int x,int y,int ww,String title,boolean timer){
  rect(x,y,ww,84,0xeb0c1113);
  if(timer)brand(x+25,y+42,22);
  else{
   modeIcon(r.match.mode(),x+38,y+42,29,FOG);
   mapName(r.match.title(),x+68,y+42,26,SOFTWHITE,ww/2-252);
  }
  ui(title,x+ww/2,y+42,38,TEXT,1,600,Math.min(ww-454,511));
  if(timer)ui(r.clock(),x+ww-102,y+42,34,AMBER,2,600,171);
  close(x+ww-68,y+16);
 }
 void button(int id,String name,int x,int y,int ww,int hh,boolean primary){
  boolean hot=id==hover;
  int color=primary?hot?0xffffca75:0xffeeb25b:hot?0xff46575d:0xf42b3539;
  bevel(x,y,ww,hh,color,hot);
  if(hot)outline(x,y,ww,hh,primary?0xffffefbf:TEXT,keyboard?4:2);
  ui(name,x+ww/2,y+hh/2,24,primary?0xff191b1a:TEXT,1,600,ww-24);
 }
 void vote(){
  head(VX,VY,SPAN,"Голосование",true);
  int[] n=r.votes();int sum=Arrays.stream(n).sum();
  if(r.ballot.grouped)for(int row=0;row<2;row++){
   int y=row==0?TOP:SECOND;
   ui(row==0?"2 команды":"3 команды",960,y-31,25,0xffd0dbd9,1,500,370);
  }
  for(int id:r.ballot.order)choice(r,id,n[id],cardX(r,id),cardY(r,id),CARD,cardH(r),hover==id,r.pick==id,false,false);
  rect(VX,FOOT,SPAN,78,0xe90d1214);
  ui("Проголосовали "+sum+" из "+r.totalReady(),VX+26,FOOT+39,24,SOFTWHITE,0,500,500);
  if(hover==WITHDRAW){
   button(WITHDRAW,"Снять готовность",WITHDRAW_X,FOOT+9,WITHDRAW_W,59,false);
  }else ui("Снять готовность",VE-32,FOOT+39,24,SOFTWHITE,2,500,WITHDRAW_W-24);
 }
 void members(int x,int team,java.util.List<SquadList.Group> groups){
  if(groups.isEmpty()||offsets==null)return;
  int limit=Roster.maxOffset(groups);
  int offset=Math.clamp(offsets[team],0,limit);
  Roster.draw(this,x,r.color(team),groups,offset);
  if(limit>0){
   int rail=x+Roster.TRACK;
   rect(rail,Roster.TOP,3,Roster.HEIGHT,0x24b6cece);
   rect(rail,Roster.TOP+Roster.position(offset,limit),3,Roster.THUMB,0xff98a8aa);
  }
 }
 void teams(){
  int n=r.teams(),x0=left(r),right=endX(r);
  head(x0,TY,teamWidth(r),"Выбор команды",false);
  int[] sizes=r.sizes();
  for(int i=0;i<n;i++){
   int x=teamX(r,i),cx=x+TEAM_CARD/2,ink=r.color(i),count=sizes[i];
   boolean available=r.allowed(i);
   rect(x,TC,TEAM_CARD,82,0xf21a2225);
   rect(x,TC+82,TEAM_CARD,BTN-TC-82,0xe50b1114);
   ui(r.label(i),x+27,TC+37,34,ink,0,600,TEAM_CARD-134);
   glyph(x+TEAM_CARD-78,TC+35,21,FOG,PERSON);
   ui(""+count,x+TEAM_CARD-26,TC+37,26,TEXT,2,500,41);
   members(x,i,r.groups(i));
   if(available)button(i,"Войти",x,BTN,TEAM_CARD,70,n==2);
   else{
    rect(x,BTN,TEAM_CARD,70,0xf41a2022);
    glyph(cx-64,BTN+35,22,FOG,LOCK);
    ui("Баланс",cx+18,BTN+35,24,FOG,1,500,151);
   }
  }
  rect(x0,TAIL,teamWidth(r),80,0xe90d1214);
  ui("Вернуться в лобби можно после матча",x0+25,TAIL+40,23,SOFTWHITE,0,500,teamWidth(r)-(n==3?424:60));
  if(n==3)button(AUTO,"Войти автоматически",right-370,TAIL+9,354,62,true);
 }
}
