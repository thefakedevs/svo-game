package dev.svolobby;
import java.awt.image.*;
import java.util.Objects;
import java.util.function.Supplier;
import net.minecraft.client.*;
import net.minecraft.client.gui.*;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.*;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;

final class Surface {
 final ResourceLocation id;
 final int w,h;
 final boolean blur;
 DynamicTexture texture;String last;
 Surface(String key,int w,int h){this(key,w,h,true);}
 Surface(String key,int w,int h,boolean blur){
  this.w=w;this.h=h;this.blur=blur;id=ResourceLocation.fromNamespaceAndPath("svolobby","frame/"+key);
 }
 void upload(String key,Supplier<BufferedImage> create){
  if(Objects.equals(key,last)&&texture!=null)return;
  if(texture==null){texture=new DynamicTexture(w,h,false);Minecraft.getInstance().getTextureManager().register(id,texture);}
  BufferedImage pic=create.get();
  NativeImage dest=texture.getPixels();int[] data=((DataBufferInt)pic.getRaster().getDataBuffer()).getData();
  for(int y=0,k=0;y<h;y++)for(int x=0;x<w;x++){
   int c=data[k++];dest.setPixelRGBA(x,y,(c&0xff00ff00)|((c>>16)&255)|((c&255)<<16));
  }
  texture.upload();texture.setFilter(blur,false);last=key;
 }
 void release(){if(texture!=null){Minecraft.getInstance().getTextureManager().release(id);texture=null;last=null;}}
 void gui(GuiGraphics gg,int x,int y,int W,int H){
  RenderSystem.enableBlend();RenderSystem.defaultBlendFunc();
  gg.blit(id,x,y,W,H,0f,0f,w,h,w,h);
  RenderSystem.disableBlend();
 }
}
