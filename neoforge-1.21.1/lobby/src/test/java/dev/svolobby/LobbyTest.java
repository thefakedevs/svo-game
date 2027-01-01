package dev.svolobby;

import com.google.gson.Gson;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import javax.imageio.ImageIO;

public final class LobbyTest {
    private static Round read(String fields, String extras) {
        String data = """
            {"now":100000,"state":{"readyCount":0,"minimum":10,"ready":false,"voteCounts":{},
            "options":[],"matchPublic":null,"closesAtMs":null,"autoStartMs":null,"teamSizes":{},
            "joinableTeams":[],"actions":["STATUS","READY"],"publicGamesEnabled":true, %s}%s}
            """.formatted(fields, extras);
        var snapshot = new Gson().fromJson(data, Round.Snapshot.class);
        return new Round(snapshot, null);
    }

    private static void check(boolean value) {
        if (!value) throw new AssertionError();
    }
    private static void save(BufferedImage img, String name) throws IOException {
        ImageIO.write(img, "png", Path.of(name+".png").toFile());
    }

    private static void radioGeometry() throws IOException {
        var model = RadioMesh.load(LobbyAssets.Source.current.open("svolobby", "scene.dat"));
        var sheet = model.texture(LobbyAssets.Source.current);
        check(sheet.getWidth() == RadioMesh.SIZE && model.materials.size() == 12);
        var lights = new HashSet<Integer>();
        for (int i = 0; i < model.faces.size(); i++) {
            var f = model.faces.get(i);
            var r = f.rect();
            check(r.A()>r.a() && r.B()>r.b());
            // The light shader must see the same outward normal as the quad winding.
            float ax=f.q().x()-f.p().x(), ay=f.q().y()-f.p().y(), az=f.q().z()-f.p().z();
            float bx=f.s().x()-f.p().x(), by=f.s().y()-f.p().y(), bz=f.s().z()-f.p().z();
            float[] cross={ay*bz-az*by, az*bx-ax*bz, ax*by-ay*bx};
            check(cross[f.axis()]*f.normal()>0);
            check(cross[(f.axis()+1)%3]==0 && cross[(f.axis()+2)%3]==0);
            if (f.axis() == 2 && f.normal() > 0 && f.part().light() >= 10) lights.add(f.part().light());
            int tile = f.part().tile();
            for (var v : List.of(f.p(), f.q(), f.r(), f.s())) {
                float u = v.u()*RadioMesh.SIZE - tile%RadioMesh.COLS*RadioMesh.TILE;
                float t = v.v()*RadioMesh.SIZE - tile/RadioMesh.COLS*RadioMesh.TILE;
                check(u >= .5f && t >= .5f && u <= RadioMesh.TILE-.5f && t <= RadioMesh.TILE-.5f);
            }
            for (int j = 0; j < i; j++) {
                var other = model.faces.get(j);
                if (f.axis() != other.axis() || f.plane() != other.plane()) continue;
                var b = other.rect();
                check(r.a() >= b.A() || r.A() <= b.a() || r.b() >= b.B() || r.B() <= b.b());
            }
        }
        for (int i=10; i<40; i++) check(lights.contains(i));
        System.out.println("PASS "+model.faces.size()+" radio faces, no coplanar overlaps, 30 LED layers, bounded UVs");
    }

    private static void screenSizes(Station first, Station.Anchor at) {
        var json = new Gson();
        var old = json.fromJson("{\"screen\":"+json.toJson(at)+"}",Station.class);
        check(old.width()==8 && old.info().contains("8×4"));
        for (int width : List.of(4,5,8)) {
            var resized=first.change(false,at).resize(width);
            check(resized.equals(json.fromJson(json.toJson(resized),Station.class)));
            check(resized.change(true,null).width()==width && resized.radio().equals(first.radio()));
            check(resized.screen().equals(at) && resized.change(false,null).width()==8);
            float scale=ScreenShape.scale(width);
            check((ScreenShape.RIGHT-ScreenShape.LEFT)*scale==width);
            check((ScreenShape.TOP-ScreenShape.BOTTOM)*scale==width/2f);
            check(ScreenShape.WIDTH*scale==2*ScreenShape.HEIGHT*scale);
            float left=.5f+ScreenShape.offset(width)+ScreenShape.LEFT*scale;
            check(left==Math.floor(left) && left+width==Math.ceil(left+width));
            check(resized.resize(8).equals(first.change(false,at)));
        }
        check(old.resize(5).info().contains("5×2,5"));
        try { old.resize(6); throw new AssertionError(); } catch(IllegalArgumentException expected) {}
    }

    private static void voteCounter(Round round) {
        for(int[] size:List.of(new int[]{1280,720},new int[]{1920,1080},new int[]{2257,1413})){
            var area=PanelLayout.fit(size[0],size[1],Menu.VOTE,0);
            var pic=new Menu(round,Menu.VOTE,-1,false,area,new int[3]).pic;
            int x=Menu.cardX(round,1),y=Menu.cardY(round,1);
            int left=(int)Math.round(area.originX()-area.left()+x*area.scale());
            int right=(int)Math.round(area.originX()-area.left()+(x+68)*area.scale());
            int top=(int)Math.round(area.originY()-area.top()+y*area.scale());
            int bottom=(int)Math.round(area.originY()-area.top()+(y+68)*area.scale());
            for(int i=left;i<right;i++){
                check(pic.getRGB(i,top)==0xff0a1012 && pic.getRGB(i,bottom-1)==0xff0a1012);
            }
            for(int j=top;j<bottom;j++){
                check(pic.getRGB(left,j)==0xff0a1012 && pic.getRGB(right-1,j)==0xff0a1012);
                check(pic.getRGB(right,j)==0xfc1b2527);
            }
        }
        var icon=new Tactical(104,104);
        icon.prepareCanvas();
        icon.g.translate(.25,.33);
        icon.g.scale(2257./1920,2257./1920);
        icon.modeIcon("CTF",44,44,34,0xffbcc8c6);
        icon.g.dispose();
        int solid=0;
        for(int y=0;y<104;y++)for(int x=0;x<104;x++){
            int pixel=icon.pic.getRGB(x,y);
            if(pixel==0)continue;
            check(pixel==0xffbcc8c6);
            solid++;
        }
        check(solid>100);
        System.out.println("PASS flush counter edges and solid icons at fractional scales");
    }

    private static void menuLayout(Round round,int mode) {
        for (int[] size : List.of(new int[]{854,480},new int[]{1280,720},new int[]{1920,1080},
              new int[]{2257,1413},new int[]{3440,1440},new int[]{3840,2160})) {
            int fw=size[0],fh=size[1];
            var area=PanelLayout.fit(fw,fh,mode,round.teams());
            check(area.left()>=0 && area.top()>=0 && area.left()+area.width()<=fw && area.top()+area.height()<=fh);
            for(int guiScale=1;guiScale<=4;guiScale++){
                int gw=Math.ceilDiv(fw,guiScale),gh=Math.ceilDiv(fh,guiScale);
                boolean vote=mode==Menu.VOTE;
                for(int i=0;i<(vote?round.ballot.count:round.teams());i++){
                    int x=vote?Menu.cardX(round,i)+Menu.CARD/2:Menu.centerX(round,i);
                    int y=vote?Menu.cardY(round,i)+Menu.cardH(round)/2:Menu.BTN+35;
                    double mx=(area.originX()+(x+.5)*area.scale())*gw/fw;
                    double my=(area.originY()+(y+.5)*area.scale())*gh/fh;
                    int hitX=area.inputX(mx,gw),hitY=area.inputY(my,gh);
                    check(hitX==x && hitY==y);
                    check(Menu.hit(round,mode,hitX,hitY)==(vote||round.allowed(i)?i:-1));
                    if(!vote)check(Roster.at(round,hitX,Roster.TOP)==i);
                }
            }
        }
    }

    public static void main(String[] args) throws Exception {
        LobbyAssets.Source.current = (ns, path) -> Objects.requireNonNull(
            LobbyTest.class.getResourceAsStream("/assets/"+ns+"/"+path), path);
        var idle = read("\"phase\":\"LOBBY\"","");
        check(idle.phase == Round.Step.GATHER && idle.totalReady() == 0 && idle.minimum == 10);
        check(RadioHint.forPlayer(idle, false,true,false) == null);
        check(RadioHint.forPlayer(idle,true,false,false) == RadioHint.READY);
        check(new Gson().toJson(Station.EMPTY).equals("{}"));
        var at = new Station.Anchor(9, -60, 2, "north");
        var first = Station.EMPTY.change(true, at);
        screenSizes(first,at);
        radioGeometry();
        check(first.screen() == null && first.radio().equals(at));
        check(first.change(false,at).change(true,null).screen().equals(at));
        check(first.change(true,null).empty());
        var json = new Gson();
        var cfg = new LobbyServer.Layout(1, Station.EMPTY,20,4.6,80,BroadcastFiles.Program.EMPTY);
        check(cfg.equals(json.fromJson(json.toJson(cfg), LobbyServer.Layout.class)));
        var closed = read("\"phase\":\"LOBBY\",\"publicGamesEnabled\":false",",\"opening\":3700000");
        check(closed.phase == Round.Step.CLOSED && closed.openingSeconds()==3600);
        check(RadioHint.forPlayer(closed,true,true,false)==RadioHint.CLOSED);
        var slots = new BroadcastFiles.Program("SVO",List.of(new BroadcastFiles.Slot("",7,0),
            new BroadcastFiles.Slot("d".repeat(64),3,200)));
        var program = new ScreenProgram(Path.of("."), slots, Set.of("d".repeat(64)));
        check(program.cue(6999).key().isEmpty() && !program.cue(7000).key().isEmpty() && program.cue(10000).key().isEmpty());
        program.close();
        Standby.use(new ScreenProgram(Path.of("."), BroadcastFiles.Program.EMPTY, Set.of()));
        var ready = read("\"phase\":\"LOBBY\",\"ready\":true,\"readyCount\":7,\"minimum\":12","");
        check(ready.minimum==12 && ready.canWithdraw() && ready.totalReady()==7);
        check(RadioHint.forPlayer(ready,true,false,true)==RadioHint.WITHDRAW);
        var frame = Standby.still(idle,-1);
        var pose = Standby.pose(3700);
        var g = frame.createGraphics();
        g.drawImage(Standby.logo(),(int)pose.x(),(int)pose.y(),null);
        g.dispose();
        save(frame,"waiting");
        save(Standby.still(closed,3600),"closed");
        var options = new ArrayList<Round.Option>();
        for(int i=0;i<6;i++) options.add(new Round.Option("m"+i,"Карта "+i%3+" · Trigger",i%3==2?"ctf":"trigger",i<3?2:3));
        var vote = read("""
            "phase":"VOTING","ready":true,"readyCount":10,"actions":["STATUS","READY","VOTE"],
            "selected":"m3","votingId":"v","closesAtMs":130000,"options":%s,"voteCounts":{"m3":5,"m0":2}
            """.formatted(json.toJson(options)), "");
        check(vote.canVote() && vote.pick==3 && vote.leader()==3 && vote.ballot.count==6);
        for(int i=0;i<6;i++)check(Menu.hit(vote,Menu.VOTE,Menu.cardX(vote,i)+15,Menu.cardY(vote,i)+22)==i);
        var ballot = new Broadcast(vote);ballot.display();
        check(BlockFace.fits("Васькоград Урюпинск · 2 — Триггер"));
        check(BlockFace.fits("Голосование 00:28 Проголосовали 5 из 10 Снять готовность"));
        check(BlockFace.fits("Выбор команды Баланс Войти автоматически Вернуться в лобби можно после матча"));
        menuLayout(vote,Menu.VOTE);
        voteCounter(vote);
        save(new Menu(vote,Menu.VOTE,0,false,PanelLayout.fit(1280,720,Menu.VOTE,0),new int[3]).pic,"ballot");
        var ab = read("""
            "phase":"VOTING","ready":false,"options":%s,"votingId":"v","closesAtMs":130000
            """.formatted(json.toJson(options)), "");
        check(ab.leader()==-1 && !ab.canVote() && RadioHint.forPlayer(ab,true,false,false)==RadioHint.JOIN_VOTE);
        var roster = new ArrayList<Round.Side>();
        for(String id:List.of("blue","red","green")){
            var players = new ArrayList<SquadList.Player>();
            for(int i=0;i<19;i++)players.add(new SquadList.Player("Player"+i,
                i>6 ? null : new SquadList.Squad("1","Длинное название сквада для проверки"),
                i==1?new SquadList.Badge("🌧","#05aaef"):null));
            roster.add(new Round.Side(id,Map.of("red","Красные","blue","Синие","green","Зелёные").get(id),players));
        }
        String teams = ",\"teams\":"+json.toJson(roster);
        String common = """
            "match":{"id":"m1","name":"Васькоград · Trigger","mode":"trigger","teams":3},
            "matchId":"match","matchPublic":true,"actions":["STATUS","JOIN"],"joinableTeams":["green"]
            """;
        var live=read(common+",\"phase\":\"IN_GAME\"",teams);
        check(live.allowed(2) && !live.allowed(0) && !live.allowed(1) && live.groups(0).size()==2);
        check(Roster.maxOffset(live,0)>0 && live.match.title().equals("Васькоград"));
        menuLayout(live,Menu.TEAM);
        save(new Menu(live,Menu.TEAM,2,false,PanelLayout.fit(1280,720,Menu.TEAM,3),new int[]{0,28,600}).pic,"teams");
        System.out.println("PASS Minecraft menu glyphs, native pixels and input at 6 resolutions and 4 GUI scales");
        var privateMatch=read(common+",\"matchPublic\":false,\"phase\":\"IN_GAME\"","");
        check(privateMatch.phase==Round.Step.UNAVAILABLE && !privateMatch.allowed(0));
        var finished=read(common+",\"phase\":\"FINISHING\",\"result\":{\"winnerId\":\"red\",\"scores\":{\"blue\":233,\"red\":557,\"green\":100}}", teams);
        check(finished.resultScores() && finished.result(1)==557);
        var results=new Broadcast(finished);results.display();
        check(!live.resultScores());
        Standby.use(null);
        System.out.println("PASS empty placement, readiness, closed schedule, playlist, ballots, public display, badges, scrolling, join restrictions and results");
    }
}
