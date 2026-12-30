package dev.svolobby;

import net.minecraft.client.gui.GuiGraphics;
import dev.svolobby.art.render.PresetCardTexture;
import static dev.svolobby.Menu.*;

final class MovingCards {
 private final PresetCardTexture[] slots=new PresetCardTexture[Ballot.LIMIT];
 void release(){for(var slot:slots)if(slot!=null)slot.close();}
 void draw(GuiGraphics gg,Round round,int focus,long now){
  for(int i=0;i<round.ballot.count;i++){
   var art=LobbyClient.picture(round.ballot.options[i].id());
   if(art==null||art.clip()==null)continue;
   if(slots[i]==null)slots[i]=new PresetCardTexture();
   int border=round.pick==i?5:focus==i?3:0;
   slots[i].draw(gg,art,focus==i,now,cardX(round,i),cardY(round,i)+68,CARD,cardH(round)-68,border,true);
  }
 }
}
