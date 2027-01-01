package dev.svolobby;
import java.util.*;

// A tile keeps its original vote index even if it is displayed in a different row.
final class Ballot {
 static final int LIMIT=6;
 record Choice(String id,String title,String mode,int teams){}
 final Choice[] options;
 final int[] order;
 final int count,top;
 final boolean grouped;
 final boolean[] repeated;
 Ballot(Choice... input){
  count=input.length;
  if(count<1||count>LIMIT)throw new IllegalArgumentException("Expected 1..6 choices");
  options=input.clone();order=new int[count];repeated=new boolean[count];
  int two=0;boolean same=false;
  for(int i=0;i<count;i++){
   var q=options[i];if(q.teams()==2)two++;
   order[i]=i;
   for(int j=0;j<i;j++){
    var p=options[j];
    if(q.title.equals(p.title)&&q.mode().equals(p.mode())&&q.teams()!=p.teams()){
     repeated[i]=repeated[j]=same=true;
    }
   }
  }
  grouped=same&&two<=3&&count-two<=3;
  top=grouped?two:count<=3?count:(count+1)/2;
  if(grouped){
   int a=0,b=two;
   for(int i=0;i<count;i++)order[options[i].teams()==2?a++:b++]=i;
  }
 }
 String name(int i){
  var q=options[i];return !grouped&&repeated[i]?q.title+" · "+q.teams():q.title;
 }
 boolean single(){return count==top;}
 int pos(int id){for(int i=0;i<count;i++)if(order[i]==id)return i;throw new IllegalArgumentException("Unknown choice");}
 int row(int id){return pos(id)<top?0:1;}
 int x(int center,int id,int w,int gap){
  int p=pos(id),cols=p<top?top:count-top,col=p<top?p:p-top;
  return center+(2*col+1-cols)*(w+gap)/2-w/2;
 }
 int vertical(int id,boolean down,int before,int after){
  int p=pos(id);
  if(down)return p>=top||single()?after:order[top+Math.min(p,count-top-1)];
  return p<top?before:order[Math.min(top-1,p-top)];
 }
}
