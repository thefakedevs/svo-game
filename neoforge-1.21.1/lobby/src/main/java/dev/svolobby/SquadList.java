package dev.svolobby;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

// Presentation only. Group the players already on this side. Never add offline squad members,
// never infer membership from a displayed tag, and never move a player for the sake of the list.
final class SquadList {
 record Squad(String id,String name) {}
 record Badge(String symbol,String color) {
  Badge {
   if(symbol==null||symbol.codePointCount(0,symbol.length())!=1||color==null||!color.matches("#[0-9A-Fa-f]{6}"))
    throw new IllegalArgumentException("Expected one LuckPerms glyph and RGB color");
  }
  int argb(){return 0xff000000|Integer.parseInt(color.substring(1),16);}
 }
 record Player(String nick,Squad squad,Badge badge) {
  Player(String nick,Squad squad){this(nick,squad,null);}
 }
 record Group(Squad squad,List<Player> members) {
  String label(){return squad==null?"Без сквада":squad.name().strip();}
 }
 static List<Group> groups(List<Player> present){
  var groups=new LinkedHashMap<String,List<Player>>();
  var alone=new ArrayList<Player>();
  for(var player:present){
   var squad=player.squad();
   if(squad==null||squad.id()==null||squad.id().isBlank()||squad.name()==null||squad.name().isBlank()){
    alone.add(player);
   }else groups.computeIfAbsent(squad.id(),k->new ArrayList<>()).add(player);
  }
  var out=new ArrayList<Group>();
  for(var batch:groups.values())out.add(new Group(batch.getFirst().squad(),List.copyOf(batch)));
  if(!alone.isEmpty())out.add(new Group(null,List.copyOf(alone)));
  return List.copyOf(out);
 }

}
