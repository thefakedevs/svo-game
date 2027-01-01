package dev.svolobby;
import static java.lang.Math.*;
class Broadcast extends Tactical{
 final Round r;
 static final int CUT=681,BAR=92;
 Broadcast(Round a){r=a;pixels=r.style==1;mixed=r.style==2;}
 void head(String key,String status,int tint){
  rect(0,0,w,h,0xff12191b);rect(0,0,w,BAR,0xff0a0f11);
  brand(30,BAR/2,25);
  ui(key,w/2,BAR/2,35,tint,1,600,490);
  boolean t=status.contains(":")&&!status.contains("–");
  ui(status,w-32,BAR/2,t?39:31,t?AMBER:SOFTWHITE,2,500,329);
 }
 void table(){
  crop(view(r.match.id()),0,BAR,CUT,h-BAR-77);
  rect(0,h-77,CUT,77,0xff0e1416);
  mapName(r.match.title()+" — "+r.match.mode(),28,h-39,29,0xffb7c3c4,CUT-48);
  boolean scores=r.resultScores();
  int row=350/r.teams();
  ui(scores?"Итоговый счёт":"Игроков в команде",CUT+37,158,29,FOG,0,500,437);
  for(int i=0;i<r.teams();i++){
   int cy=209+i*row+row/2;
   ui(r.label(i),CUT+37,cy,39,r.color(i),0,500,275);
   ui(Integer.toString(scores?r.result(i):r.size(i)),1162,cy,49,TEXT,2,600,135);
  }
 }
 void ballot(){
  pixels=true;
  int[] v=r.votes();int leader=r.leader();
  head("Голосование",r.clock(),SOFTWHITE);
  var deck=r.ballot;
  if(deck.grouped){
   ui("2 команды",600,114,24,FOG,1,500,310);ui("3 команды",600,365,24,FOG,1,500,310);
  }
  for(int id:deck.order){
   int x=deck.x(600,id,386,10);
   int y=deck.single()?196:BAR+(deck.grouped?45:12)+deck.row(id)*(deck.grouped?250:247);
   int high=deck.single()?302:deck.grouped?201:237;
   choice(r,id,v[id],x,y,386,high,false,false,true,id==leader);
  }
 }
 void display(){
  switch(r.phase){
   case VOTING->ballot();
   case DRAFT,LOADING->{head(r.phase==Round.Step.LOADING?"Запуск матча":"Сбор команд",r.clock(),SOFTWHITE);table();}
   case LIVE->{head("Матч идёт",r.canJoin()?"Вход открыт":r.queued?"В очереди":"",SEA);table();}
   case RESULTS->{head("Матч окончен","",SOFTWHITE);table();}
   default->throw new IllegalStateException("Expected a live match");
  }
  g.dispose();
 }
}
