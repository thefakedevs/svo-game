package dev.svolobby;

// One native line for the state and the action, chosen from the same
// conditions as LobbyClient.interact. No radio overlay on the playing field.
enum RadioHint {
 READY("ПКМ","Подтвердить готовность"),
 CONFIRMED("",""),
 WITHDRAW("Shift + ПКМ","Отменить"),
 JOIN_VOTE("ПКМ","Присоединиться к голосованию"),
 OPEN_VOTE("ПКМ","Открыть голосование"),
 JOIN_DRAFT("ПКМ","Участвовать в матче"),
 QUEUE("ПКМ","Встать в очередь с автовыбором команды"),
 TEAM("ПКМ","Выбрать команду"),
 ASSIGNED("",""), LOADING("",""), QUEUED("",""), RESULT("",""), CLOSED("","");

 static final int LIGHT=0xffffff, MINT=0x9fe5a9, SKY=0x8ac4ff, AMBER=0xffbb58;
 record Line(String status,int tint,String key,String action){
  String gap(){return status.isEmpty()||key.isEmpty()?"":"    ";}
  String tail(){return key.isEmpty()?action:" — "+action;}
  String plain(){return status+gap()+key+tail();}
 }
 final String key,text;
 RadioHint(String key,String text){this.key=key;this.text=text;}
 Line line(Round r){
  String status="",action=text;int tint=LIGHT;
  switch(this){
   case CONFIRMED,WITHDRAW->{
    if(r.phase==Round.Step.GATHER){status="Вы готовы  "+r.totalReady()+"/"+r.minimum;tint=MINT;}
    else action="Снять готовность";
   }
   case ASSIGNED->{status=(r.side<0?"Вы готовы":r.label(r.side))+(r.clock().isEmpty()?"":"  ·  Старт через "+r.clock());tint=SKY;}
   case LOADING->status="Загрузка карты  ·  "+r.match.title();
   case QUEUED->status="Вы в очереди";
   case RESULT->{status="Матч окончен";tint=SKY;}
   case CLOSED->{
    status="EDITING".equals(r.state.phase())?"Редактор карты открыт":r.phase==Round.Step.LIVE?"Вход закрыт":"Набор закрыт";
    tint=AMBER;
   }
   case OPEN_VOTE->action+="  ·  "+r.clock();
   default->{}
  }
  return new Line(status,tint,key,action);
 }
 static RadioHint forPlayer(Round r,boolean onRadio,boolean emptyHand,boolean shift){
  if(shift&&r.canWithdraw()&&(onRadio||r.phase==Round.Step.DRAFT||r.phase==Round.Step.VOTING))return WITHDRAW;
  return switch(r.phase){
   case GATHER->onRadio&&r.has("READY")?(r.ready?WITHDRAW:READY):r.justReady()?CONFIRMED:null;
   case VOTING->r.canVote()?(onRadio||emptyHand?OPEN_VOTE:null):onRadio&&!r.ready&&r.has("READY")?JOIN_VOTE:null;
   case DRAFT->r.ready?(onRadio&&r.canWithdraw()?WITHDRAW:ASSIGNED):onRadio&&r.has("READY")?JOIN_DRAFT:null;
   case LOADING->r.state.committed()?LOADING:r.queued?QUEUED:onRadio&&r.canJoin()?QUEUE:null;
   case LIVE->onRadio?(r.canJoin()?TEAM:r.queued?QUEUED:CLOSED):null;
   case CLOSED,UNAVAILABLE->onRadio?CLOSED:null;
   case RESULTS->onRadio?RESULT:null;
  };
 }
}
