package dev.svolobby;

import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

// The server supplies an ordered list of timed slots. The renderer never runs a
// media player or FFmpeg. Prepared JPEG frames are indexed and decoded off-thread.
final class ScreenProgram {
 static final int FPS=30, VIDEO_W=960, VIDEO_H=408;
 record Slot(String key,long durationMs){}
 record Cue(String key,long positionMs){}
 record Frame(String key,int index,BufferedImage image){}
 final List<Slot> list;
 final String text;
 final long cycleMs;
 final Path dir;
 private final Map<String,CompletableFuture<Tape>> tapes=new ConcurrentHashMap<>();
 private final Set<String> failed=ConcurrentHashMap.newKeySet();
 private final ExecutorService worker=Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon().name("lobby-screen").factory());
 private volatile Frame decoded;
 private volatile boolean decoding;

 ScreenProgram(Path folder,BroadcastFiles.Program spec,Set<String> available){
  dir=folder;
  text=spec.screensaverText()!=null&&spec.screensaverText().matches("[A-Za-zА-Яа-яЁё0-9]{1,8}")?spec.screensaverText():"SVO";
  var entries=new ArrayList<Slot>();
  for(var item:spec.playlist()){
   if(item.durationSeconds()<1||item.durationSeconds()>3600)continue;
   String key=item.hash();
   if(key.isEmpty()||!available.contains(key))entries.add(new Slot("",item.durationSeconds()*1000L));
   else if(key.matches("[0-9a-f]{64}"))entries.add(new Slot(key+".mjpg",item.durationSeconds()*1000L));
  }
  list=List.copyOf(entries);
  cycleMs=list.stream().mapToLong(Slot::durationMs).sum();
 }
 static String countdown(int remaining){
  return String.format(Locale.ROOT,"%02d:%02d:%02d",remaining/3600,remaining/60%60,remaining%60);
 }
 Cue cue(long timeMs){
  long cycle=cycleMs;
  if(!failed.isEmpty())for(var slot:list)if(failed.contains(slot.key))cycle-=slot.durationMs;
  if(cycle>0){
   long pos=Math.floorMod(timeMs,cycle);
   for(Slot slot:list){
    if(failed.contains(slot.key))continue;
    if(pos<slot.durationMs)return new Cue(slot.key,pos);
    pos-=slot.durationMs;
   }
  }
  return new Cue("",timeMs);
 }
 void prime(){
  for(Slot s:list)if(!s.key.isEmpty())index(s.key);
 }
 private CompletableFuture<Tape> index(String key){
  return tapes.computeIfAbsent(key,id->CompletableFuture.supplyAsync(()->{
   try{return new Tape(dir.resolve(id));}
   catch(IOException ex){skip(id,ex);return null;}
  },worker));
 }
 private void skip(String key,Throwable failure){
  if(failed.add(key))System.err.println("Skipped lobby video "+key+": "+failure.getMessage());
 }
 Frame frame(long timeMs){
  var at=cue(timeMs);
  if(at.key.isEmpty())return null;
  Tape tape=index(at.key).getNow(null);
  if(tape==null)return null;
  int i=tape.frameAt(at.positionMs);
  Frame last=decoded;
  if(last!=null&&at.key.equals(last.key)&&last.index==i)return last;
  if(!decoding){
   decoding=true;
   worker.execute(()->{
    try{decoded=new Frame(at.key,i,tape.read(i));}
    catch(Exception ex){skip(at.key,ex);}
    finally{decoding=false;}
   });
  }
  return last!=null&&at.key.equals(last.key)?last:null;
 }
 void close(){worker.shutdownNow();}
 // FFmpeg emits consecutive JPEGs with no metadata or embedded thumbnails.
 // Keep offsets and one displayed frame, not a decoded copy of a whole movie.
 static final class Tape {
  private final Path file;
  private final int[] ends;
  Tape(Path file)throws IOException{
   this.file=file;
   if(!Files.isRegularFile(file,NOFOLLOW_LINKS)||Files.size(file)>536870912L)throw new IOException("Invalid media size");
   int pos=0,previous=-1,n=0;
   int[] offsets=new int[1024];
   try(var in=Files.newInputStream(file,NOFOLLOW_LINKS)){
    byte[] buf=new byte[65536];
    for(int count;(count=in.read(buf))>0;){
     if(Thread.currentThread().isInterrupted())throw new InterruptedIOException();
     for(int j=0;j<count;j++){
      int b=buf[j]&255;
      ++pos;
      if(previous==255&&b==217){
       if(n>=3600*FPS)throw new IOException("Too many frames");
       if(n+1==offsets.length)offsets=Arrays.copyOf(offsets,offsets.length*2);
       offsets[++n]=pos;
      }
      previous=b;
     }
    }
   }
   if(n==0||pos!=offsets[n])throw new IOException("Empty or truncated movie");
   ends=Arrays.copyOf(offsets,n+1);
   read(0);
  }
  int count(){return ends.length-1;}
  int frameAt(long elapsed){return (int)(elapsed*FPS/1000%count());}
  BufferedImage read(int i)throws IOException{
   int len=ends[i+1]-ends[i];
   if(len<4||len>4_194_304)throw new IOException("Invalid frame length");
   var data=java.nio.ByteBuffer.allocate(len);
   try(var channel=Files.newByteChannel(file,StandardOpenOption.READ,NOFOLLOW_LINKS)){
    channel.position(ends[i]);
    while(data.hasRemaining())if(channel.read(data)<0)throw new EOFException();
   }
   try(var input=new MemoryCacheImageInputStream(new ByteArrayInputStream(data.array()))){
    var reader=ImageIO.getImageReadersByFormatName("JPEG").next();
    try{
     reader.setInput(input,true,true);
     if(reader.getWidth(0)!=VIDEO_W||reader.getHeight(0)!=VIDEO_H)throw new IOException("Unexpected frame dimensions");
     return reader.read(0);
    }finally{reader.dispose();}
   }
  }
 }
}
