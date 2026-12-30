package dev.svolobby;

import dev.svolobby.mixin.ActionBarAccess;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import static dev.svolobby.LobbyClient.*;

final class RadioActionBar {
 private static Component own;
 private static RadioHint.Line shown;
 private RadioActionBar(){}

 static void tick(ClientTickEvent.Post event){
  if(mc==null||mc.gui==null)return;
  boolean visible=valid()&&mc.screen==null&&mc.getOverlay()==null&&mc.isWindowActive()
    &&!mc.options.hideGui&&!mc.options.keyPlayerList.isDown();
  RadioHint hint=visible?RadioHint.forPlayer(round,aiming(),mc.player.getMainHandItem().isEmpty(),Screen.hasShiftDown()):null;
  if(hint!=null||own!=null)update(mc.gui,hint,round);
 }
 static void update(Gui gui,RadioHint hint,Round r){
  ActionBarAccess slot=(ActionBarAccess)(Object)gui;
  // A new server message, a record or another mod may have replaced our component.
  // Never clear it, even if its text happens to match a radio hint.
  if(slot.svolobby$current()!=own){
   own=null;shown=null;
   if(slot.svolobby$remaining()>0)return;
  }
  if(hint==null){
   if(own!=null)slot.svolobby$remaining(0);
   own=null;shown=null;return;
  }
  var info=hint.line(r);
  if(info.equals(shown)&&(hint==RadioHint.CONFIRMED||slot.svolobby$remaining()>25))return;
  var line=Component.empty();
  if(!info.status().isEmpty())line.append(Component.literal(info.status()).withColor(info.tint()));
  if(!info.key().isEmpty()){
   line.append(info.gap());
   line.append(Component.literal(info.key()).withStyle(ChatFormatting.GOLD));
   line.append(info.tail());
  }
  gui.setOverlayMessage(line,false);
  own=line;shown=info;
 }
}
