package com.verity.checkers

import android.os.Bundle
import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

class MainActivity:ComponentActivity() {
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val game=Game(this)
        setContent { Verity(game) }
    }
}

private data class Snapshot(val pos:Position,val yellow:Long,val blue:Long)
private class Game(context:Context) {
    private val prefs=context.getSharedPreferences("verity",Context.MODE_PRIVATE)
    var mode by mutableStateOf(0) // 0 bot, 1 local, 2 training
    var level by mutableIntStateOf(2)
    var minutes by mutableIntStateOf(0)
    var theme by mutableIntStateOf(prefs.getInt("theme",0))
    var sound by mutableStateOf(prefs.getBoolean("sound",true))
    var vibration by mutableStateOf(prefs.getBoolean("vibration",true))
    var rotate by mutableStateOf(prefs.getBoolean("rotate",true))
    var stats by mutableStateOf(List(3){prefs.getInt("stat"+it,0)})
    var history by mutableStateOf(listOf(Snapshot(Rules.initial(),0,0)))
    var moves by mutableStateOf(emptyList<Move>())
    var yellow by mutableLongStateOf(0)
    var blue by mutableLongStateOf(0)
    var prefix by mutableStateOf(emptyList<Int>())
    var hint by mutableStateOf<Move?>(null)
    var replay by mutableIntStateOf(-1)
    var finished by mutableStateOf<Int?>(null)
    var recorded by mutableStateOf(false)
    var active by mutableStateOf(false)
    var revision by mutableIntStateOf(0)
    private var lastSave=0L
    val pos get()=history.last().pos
    val showing get()=if(replay>=0) history[replay].pos else pos
    val legal by derivedStateOf { Rules.legal(pos) }
    val choices get()=legal.filter { it.path.take(prefix.size)==prefix }
    val destinations get()=if(prefix.isEmpty()) legal.map{it.from}.toSet() else choices.mapNotNull{it.path.getOrNull(prefix.size)}.toSet()
    val botTurn get()=mode==0 && pos.turn==-1
    init { restore() }
    fun newGame(m:Int,l:Int,t:Int) {
        mode=m;level=l;minutes=t; yellow=t*60000L;blue=yellow
        history=listOf(Snapshot(Rules.initial(),yellow,blue));moves=emptyList()
        prefix=emptyList();hint=null;finished=null;recorded=false;replay=-1;active=true;revision++;save()
    }
    fun tap(i:Int):Boolean {
        if(finished!=null || botTurn || replay>=0) return false
        if(prefix.size<=1 && i in legal.map{it.from}) {
            prefix=if(prefix==listOf(i)) emptyList() else listOf(i);hint=null;return false
        }
        if(prefix.isEmpty() || i !in destinations) return false
        prefix=prefix+i
        val complete=choices.firstOrNull{it.path==prefix}
        if(complete!=null) { play(complete);return true }
        return false
    }
    fun play(m:Move) {
        if(finished!=null || m !in legal) return
        val next=Rules.apply(pos,m)
        history=history+Snapshot(next,yellow,blue);moves=moves+m
        prefix=emptyList();hint=null;revision++
        Rules.result(history.map{it.pos})?.let{finish(it)}
        save()
    }
    fun tick(ms:Long) {
        if(minutes==0 || finished!=null || replay>=0 || !active) return
        if(pos.turn==1) yellow=(yellow-ms).coerceAtLeast(0) else blue=(blue-ms).coerceAtLeast(0)
        if(yellow==0L || blue==0L) finish(if(yellow==0L) -1 else 1)
        val now=SystemClock.elapsedRealtime()
        if(now-lastSave>=1000){lastSave=now;save()}
    }
    private fun finish(result:Int) {
        finished=result
        if(!recorded) {
            val i=when(result){1->0;-1->1;else->2}
            stats=stats.mapIndexed { n,v->if(i==n) v+1 else v }
            recorded=true
            val e=prefs.edit();stats.forEachIndexed{n,v->e.putInt("stat"+n,v)};e.apply()
        }
        save()
    }
    fun undo() {
        if(history.size<=1 || finished!=null) return
        val n=if(mode==0 && pos.turn==1 && moves.size>=2) 2 else 1
        history=history.dropLast(n);moves=moves.dropLast(n)
        yellow=history.last().yellow;blue=history.last().blue;prefix=emptyList();hint=null;replay=-1;revision++;save()
    }
    fun settings() { prefs.edit().putInt("theme",theme).putBoolean("sound",sound).putBoolean("vibration",vibration).putBoolean("rotate",rotate).apply() }
    fun save() {
        val arr=JSONArray()
        moves.forEach{m->arr.put(JSONObject().put("p",JSONArray(m.path)).put("v",JSONArray(m.victims)))}
        val times=JSONArray();history.forEach{times.put(JSONArray(listOf(it.yellow,it.blue)))}
        val j=JSONObject().put("mode",mode).put("level",level).put("minutes",minutes).put("moves",arr).put("times",times).put("y",yellow).put("b",blue).put("active",active).put("finished",finished?:99).put("recorded",recorded)
        prefs.edit().putString("game",j.toString()).apply()
    }
    private fun restore() {
        try {
            val j=JSONObject(prefs.getString("game",null)?:return)
            mode=j.getInt("mode");level=j.getInt("level");minutes=j.getInt("minutes")
            val times=j.getJSONArray("times"); val arr=j.getJSONArray("moves")
            var p=Rules.initial()
            fun snap(i:Int)=Snapshot(p,times.getJSONArray(i).getLong(0),times.getJSONArray(i).getLong(1))
            val h=mutableListOf(snap(0));val list=mutableListOf<Move>()
            for(i in 0 until arr.length()) {
                val m=arr.getJSONObject(i)
                fun nums(a:JSONArray)=List(a.length()){a.getInt(it)}
                val move=Move(nums(m.getJSONArray("p")),nums(m.getJSONArray("v")))
                require(move in Rules.legal(p));p=Rules.apply(p,move);list.add(move);h.add(snap(i+1))
            }
            history=h;moves=list;yellow=j.getLong("y");blue=j.getLong("b");active=j.getBoolean("active")
            finished=j.getInt("finished").takeUnless{it==99};recorded=j.optBoolean("recorded")
        } catch(_:Exception) { history=listOf(Snapshot(Rules.initial(),0,0));moves=emptyList();active=false;finished=null }
    }
}
private val Mint=Color(0xFFB7D886)
private val PixelShape=RoundedCornerShape(2.dp)

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun Verity(g:Game) {
    val dark=when(g.theme){1->false;2->true;else->isSystemInDarkTheme()}
    val colors=if(dark) darkColorScheme(primary=Mint,onPrimary=Color(0xFF202917),background=Color(0xFF181A17),surface=Color(0xFF262924),surfaceVariant=Color(0xFF333B2B),outline=Color(0xFF555C4E))
        else lightColorScheme(primary=Color(0xFF42652B),onPrimary=Color.White,background=Color(0xFFEDE9DC),surface=Color(0xFFF9F5E9),surfaceVariant=Color(0xFFDCE4CA),outline=Color(0xFF969C86))
    MaterialTheme(colorScheme=colors,shapes=Shapes(extraSmall=PixelShape,small=PixelShape,medium=PixelShape,large=PixelShape,extraLarge=PixelShape)) {
        var setup by remember{mutableStateOf(!g.active)}
        var settings by remember{mutableStateOf(false)}
        var showHistory by remember{mutableStateOf(false)}
        var stats by remember{mutableStateOf(false)}
        val haptic=LocalHapticFeedback.current
        val tone=remember{runCatching{ToneGenerator(AudioManager.STREAM_MUSIC,40)}.getOrNull()}
        DisposableEffect(tone){onDispose{tone?.release()}}
        fun feedback(){if(g.sound) tone?.startTone(ToneGenerator.TONE_PROP_BEEP,80);if(g.vibration) haptic.performHapticFeedback(HapticFeedbackType.LongPress)}
        val scope=rememberCoroutineScope()
        val current=g.revision
        LaunchedEffect(current,g.botTurn,g.active,g.finished,setup,g.replay) {
            if(g.active && !setup && g.botTurn && g.finished==null && g.replay<0) {
                val p=g.pos
                val m=withContext(Dispatchers.Default){Bot.choose(p,g.level)}
                if(g.revision==current && m!=null && g.finished==null){g.play(m);feedback()}
            }
        }
        LaunchedEffect(setup,g.active,g.replay,g.finished) {
            var last=SystemClock.elapsedRealtime()
            while(g.active && !setup && g.replay<0 && g.finished==null && g.minutes>0) {
                delay(250);val now=SystemClock.elapsedRealtime();g.tick(now-last);last=now
            }
        }
        Scaffold(topBar={TopAppBar(title={Row(verticalAlignment=Alignment.CenterVertically){
            Face(1,false,Modifier.size(36.dp))
            Column(Modifier.padding(start=8.dp)){
                Text("VERITY",fontFamily=FontFamily.Monospace,fontWeight=FontWeight.Black,letterSpacing=2.sp,fontSize=23.sp,maxLines=1)
                Text("CHECKERS / 8×8",fontFamily=FontFamily.Monospace,fontSize=10.sp,letterSpacing=1.sp,maxLines=1)
            }
        }},actions={TextButton(onClick={settings=true},contentPadding=PaddingValues(horizontal=12.dp)){Text("Настройки",fontSize=13.sp,maxLines=1)}},colors=TopAppBarDefaults.topAppBarColors(containerColor=MaterialTheme.colorScheme.background))}){padding->
            Box(Modifier.fillMaxSize().padding(padding)) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal=16.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                        PixelButton("Новая игра",Modifier.weight(1f),accent=true,onClick={setup=true})
                        PixelButton("Статистика",Modifier.weight(1f),onClick={stats=true})
                    }
                    Spacer(Modifier.height(10.dp))
                    Player(g,-1)
                    Spacer(Modifier.height(10.dp))
                    Box(Modifier.widthIn(max=480.dp).fillMaxWidth().background(Color(0xFF3D3123)).border(1.dp,Color(0xFF91754D)).padding(4.dp)){
                        Board(g,Modifier.fillMaxWidth().aspectRatio(1f)){if(g.tap(it))feedback()}
                    }
                    Spacer(Modifier.height(10.dp))
                    Player(g,1)
                    Spacer(Modifier.height(12.dp))
                    val message=when {
                        g.finished==0->"Ничья"
                        g.finished==1->"Жёлтые победили!"
                        g.finished==-1->"Синие победили!"
                        g.replay>=0->"Повтор: ${g.replay} / ${g.moves.size}"
                        g.botTurn->"Синий Verity думает…"
                        g.prefix.size>1->"Продолжи взятие"
                        g.legal.any{it.victims.isNotEmpty()}->"Взятие обязательно"
                        else->if(g.pos.turn==1)"Ход жёлтых" else "Ход синих"
                    }
                    val victoryScale=remember{Animatable(1f)}
                    LaunchedEffect(g.finished){if(g.finished!=null){victoryScale.snapTo(.75f);victoryScale.animateTo(1f,spring(dampingRatio=.38f))}else victoryScale.snapTo(1f)}
                    Text(message,modifier=Modifier.graphicsLayer{scaleX=victoryScale.value;scaleY=victoryScale.value},fontSize=14.sp,fontWeight=FontWeight.SemiBold,color=MaterialTheme.colorScheme.primary,textAlign=TextAlign.Center)
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                        PixelButton("Отмена",Modifier.weight(1f),enabled=g.moves.isNotEmpty()&&g.finished==null&&g.replay<0,onClick={g.undo()})
                        PixelButton("Подсказка",Modifier.weight(1f),enabled=!g.botTurn&&g.finished==null&&g.replay<0,onClick={
                            val r=g.revision;val p=g.pos
                            scope.launch { val m=withContext(Dispatchers.Default){Bot.choose(p,3)};if(r==g.revision&&g.replay<0&&g.finished==null){g.hint=m;g.prefix=emptyList()} }
                        })
                        PixelButton("Ходы",Modifier.weight(1f),onClick={showHistory=true})
                    }
                    if(g.replay>=0) Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                        TextButton(onClick={g.replay=(g.replay-1).coerceAtLeast(0)},enabled=g.replay>0){Text("◀")}
                        TextButton(onClick={g.replay=(g.replay+1).coerceAtMost(g.moves.size)},enabled=g.replay<g.moves.size){Text("▶")}
                        TextButton(onClick={g.replay=-1}){Text("К партии")}
                    } else if(g.finished!=null) Button(onClick={g.newGame(g.mode,g.level,g.minutes)}){Text("Реванш")}
                    Spacer(Modifier.height(12.dp))
                }
            }
        }
        if(setup) {
            var m by remember{mutableIntStateOf(g.mode)}
            var l by remember{mutableIntStateOf(g.level)}
            var t by remember{mutableIntStateOf(g.minutes)}
            AlertDialog(onDismissRequest={if(g.active)setup=false},title={Text("Новая партия")},text={
                Column(Modifier.verticalScroll(rememberScrollState())){
                    listOf("Против ИИ","Вдвоём","Тренировка").forEachIndexed{i,s->Row(Modifier.fillMaxWidth().clickable{m=i},verticalAlignment=Alignment.CenterVertically){RadioButton(selected=m==i,onClick={m=i});Text(s)}}
                    if(m==0){Text("Сложность: "+listOf("Новичок","Лёгкая","Средняя","Сложная","Эксперт")[l]);Slider(value=l.toFloat(),onValueChange={l=it.roundToInt()},valueRange=0f..4f,steps=3)}
                    Text("Время на игрока")
                    listOf(0,1,3,5,10).chunked(3).forEach{row->Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){row.forEach{n->FilterChip(selected=t==n,onClick={t=n},label={Text(if(n==0)"∞" else "$n мин")})}}}
                }
            },confirmButton={Button(onClick={g.newGame(m,l,t);setup=false}){Text("Играть")}},dismissButton={if(g.active)TextButton(onClick={setup=false}){Text("Продолжить")}})
        }
        if(settings) AlertDialog(onDismissRequest={settings=false},title={Text("Настройки")},text={Column {
            listOf("Системная","Светлая","Тёмная").forEachIndexed{i,s->Row(verticalAlignment=Alignment.CenterVertically){RadioButton(g.theme==i,{g.theme=i;g.settings()});Text(s)}}
            Setting("Звук",g.sound){g.sound=it;g.settings()}
            Setting("Вибрация",g.vibration){g.vibration=it;g.settings()}
            Setting("Поворот фигур вдвоём",g.rotate){g.rotate=it;g.settings()}
        }},confirmButton={TextButton(onClick={settings=false}){Text("Готово")}})
        if(stats) AlertDialog(onDismissRequest={stats=false},title={Text("Статистика")},text={Text("Побед жёлтых: ${g.stats[0]}\nПобед синих: ${g.stats[1]}\nНичьих: ${g.stats[2]}")},confirmButton={TextButton(onClick={stats=false}){Text("Закрыть")}})
        if(showHistory) AlertDialog(onDismissRequest={showHistory=false},title={Text("История партии")},text={Column(Modifier.heightIn(max=320.dp).verticalScroll(rememberScrollState())){
            if(g.moves.isEmpty())Text("Ходов пока нет")
            g.moves.forEachIndexed{i,m->TextButton(onClick={g.replay=i+1;showHistory=false}){Text("${i+1}. ${m.notation()}")}}
        }},confirmButton={TextButton(onClick={g.replay=0;showHistory=false}){Text("Повтор с начала")}},dismissButton={TextButton(onClick={showHistory=false}){Text("Закрыть")}})
    }
}
@Composable private fun PixelButton(label:String,modifier:Modifier=Modifier,enabled:Boolean=true,accent:Boolean=false,onClick:()->Unit) {
    val c=MaterialTheme.colorScheme
    val bg=if(accent)c.primary else c.surface
    val fg=if(accent)c.onPrimary else c.onSurface
    Box(modifier.heightIn(min=46.dp).background(Color.Black.copy(alpha=.30f),PixelShape).padding(bottom=3.dp)
        .background(if(enabled)bg else c.surfaceVariant,PixelShape)
        .border(1.dp,if(accent)c.primary else c.outline,PixelShape)
        .clickable(enabled=enabled,role=Role.Button,onClick=onClick)
        .padding(horizontal=3.dp,vertical=10.dp),contentAlignment=Alignment.Center){
        Text(label,fontSize=12.sp,fontWeight=FontWeight.SemiBold,maxLines=1,softWrap=false,overflow=TextOverflow.Ellipsis,color=fg.copy(alpha=if(enabled)1f else .38f),textAlign=TextAlign.Center)
    }
}
@Composable private fun Setting(title:String,value:Boolean,change:(Boolean)->Unit) {
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){Text(title,Modifier.weight(1f));Switch(value,change)}
}
@Composable private fun Player(g:Game,side:Int) {
    val active=g.showing.turn==side&&g.finished==null
    Surface(color=if(active)MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surface,shape=PixelShape,modifier=Modifier.fillMaxWidth(),border=BorderStroke(1.dp,if(active)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline)) {
        Row(Modifier.padding(horizontal=10.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically) {
            Face(side,false,Modifier.size(38.dp))
            Column(Modifier.weight(1f).padding(start=10.dp)){
                Text(if(side==1)"Жёлтый Verity" else "Синий Verity",fontSize=15.sp,fontWeight=FontWeight.Bold,maxLines=1,overflow=TextOverflow.Ellipsis)
                Text("${g.showing.board.count{it*side>0}} фигур"+if(side==-1&&g.mode==0)" · Бот" else "",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val time=if(side==1)g.yellow else g.blue
            Text(if(g.minutes==0)"∞" else "%02d:%02d".format((time+999)/60000,(time+999)/1000%60),style=MaterialTheme.typography.headlineSmall)
        }
    }
}
@Composable private fun Board(g:Game,modifier:Modifier,onTap:(Int)->Unit) {
    val p=g.showing
    val last=if(g.replay>=0)g.moves.getOrNull(g.replay-1) else g.moves.lastOrNull()
    val moving=remember{Animatable(1f)}
    LaunchedEffect(g.moves.size,g.replay) { if(g.replay<0&&last!=null){moving.snapTo(0f);moving.animateTo(1f,tween((160*(last.path.size-1)).coerceAtMost(600),easing=FastOutSlowInEasing))}else moving.snapTo(1f) }
    val angle by animateFloatAsState(if(g.mode==1&&g.rotate&&p.turn==-1)180f else 0f,tween(250),label="flip")
    val light=Color(0xFFDED5B7);val dark=Color(0xFF596B46)
    val board=p.board.toMutableList()
    if(g.replay<0&&g.prefix.size>1) {
        val from=g.prefix.first();val to=g.prefix.last();var piece=board[from];board[from]=0
        if(g.prefix.any{(piece==1&&it/8==0)||(piece==-1&&it/8==7)})piece*=2
        board[to]=piece
    }
    BoxWithConstraints(modifier) {
        val cell=maxWidth/8
        Column {
            for(r in 0..7) Row {
                for(c in 0..7) {
                    val i=r*8+c
                    val selected=g.replay<0&&i==g.prefix.lastOrNull()
                    val dest=g.replay<0&&g.finished==null&&!g.botTurn&&g.prefix.isNotEmpty()&&i in g.destinations
                    val highlighted=i==last?.from||i==last?.to
                    val hint=g.replay<0&&(i==g.hint?.from||i==g.hint?.path?.getOrNull(1))
                    val bg=when{selected->Color(0xFF8DA859);hint->Color(0xFFBD9C48);highlighted->Color(0xFF7C8C58);(r+c)%2==0->light;else->dark}
                    Box(Modifier.size(cell).background(bg).semantics{contentDescription="${'a'+c}${8-r}, "+when(board[i]){1->"жёлтая";2->"жёлтая дамка";-1->"синяя";-2->"синяя дамка";else->"пусто"}}.clickable{onTap(i)},contentAlignment=Alignment.Center){
                        Canvas(Modifier.matchParentSize()){
                            val unit=size.width/8f
                            for(y in 0..7)for(x in 0..7){
                                val hash=(i*37+x*13+y*71+x*y*3)%23
                                if(hash<4) drawRect(if(hash==0)Color.White.copy(alpha=.065f) else Color.Black.copy(alpha=.035f),Offset(x*unit,y*unit),Size(unit,unit))
                            }
                            if(selected)drawRect(Color(0xFFE7F2AE),Offset(2.dp.toPx(),2.dp.toPx()),Size(size.width-4.dp.toPx(),size.height-4.dp.toPx()),style=Stroke(2.dp.toPx()))
                        }
                        if(dest) Box(Modifier.size(cell*0.23f).background(Color(0xCCE9F3B1),PixelShape))
                        if(g.replay<0 && g.finished==null && !g.botTurn && g.prefix.isEmpty() && i in g.destinations && board[i]!=0)
                            Box(Modifier.size(cell*.94f).border(1.dp,Color(0xFFB5CF80),PixelShape))
                    }
                }
            }
        }
        // Keep captured faces visible briefly and fade them as the move progresses.
        val prior=g.history.getOrNull(g.history.lastIndex-1)?.pos
        if(g.replay<0 && last!=null && prior!=null && moving.value<1f) {
            for((n,v) in last.victims.withIndex()) {
                val alpha=(1f-(moving.value*last.victims.size-n).coerceIn(0f,1f))
                val q=prior.board[v]
                if(q!=0) Face(q,abs(q)==2,Modifier.offset(cell*(v%8),cell*(v/8)).size(cell).padding(3.dp).graphicsLayer{this.alpha=alpha;scaleX=.7f+.3f*alpha;scaleY=scaleX;rotationZ=angle})
            }
        }
        // Render above cells so the moving face is not clipped by its destination.
        for(i in 0..63) if(board[i]!=0) {
            val q=board[i]
            val anim=g.replay<0&&g.prefix.isEmpty()&&last?.to==i
            val route=if(anim)last!!.path else listOf(i,i)
            val progress=if(anim)moving.value*(route.size-1) else 1f
            val segment=progress.toInt().coerceIn(0,route.lastIndex-1)
            val from=route[segment];val to=route[segment+1];val f=(progress-segment).coerceIn(0f,1f)
            val dx=(from%8+(to%8-from%8)*f)*cell.value
            val dy=(from/8+(to/8-from/8)*f)*cell.value
            val promoted=anim&&abs(q)==2&&abs(prior?.board?.get(last!!.from)?:q)==1
            val scale=if(promoted)1f+.13f*sin(moving.value*Math.PI).toFloat() else 1f
            Face(q,abs(q)==2&&(!promoted||moving.value>.55f),Modifier.offset(dx.dp,dy.dp).size(cell).padding(3.dp).graphicsLayer{rotationZ=angle;scaleX=scale;scaleY=scale})
        }
    }
}
// Original 24-pixel sprite, not a rescaled emoji. Every pixel is a flat color.
private fun sprite(piece:Int,king:Boolean):IntArray {
    val pixels=IntArray(24*24)
    fun put(x:Int,y:Int,c:Int){if(x in 0..23 && y in 0..23)pixels[y*24+x]=c}
    val cy=if(king)13f else 11.5f
    val radius=if(king)9f else 10f
    for(y in 0..23)for(x in 0..23){
        val dx=x-11.5f;val dy=y-cy
        val d=dx*dx+dy*dy
        if(d<=radius*radius){
            val shade=when{
                d>(radius-1)*(radius-1)->1
                dy>radius*.55f->2
                dy< -radius*.65f && dx<2->4
                else->3
            }
            put(x,y,shade)
        }
    }
    val eyeY=if(king)9 else 8
    for(x in listOf(8,15))for(y in eyeY..eyeY+3){put(x,y,5);if(y in eyeY+1..eyeY+2)put(x+1,y,5)}
    // The characteristic wide, upturned Verity smile with small corner hooks.
    val mouthY=if(king)13 else 12
    val smile=listOf(5 to 0,6 to -1,6 to 0,7 to 1,8 to 2,9 to 3,10 to 3,11 to 4,12 to 4,13 to 3,14 to 3,15 to 2,16 to 1,17 to 0,17 to -1,18 to 0)
    for((x,y) in smile){put(x,mouthY+y,5);if(x in 7..16)put(x,mouthY+y+1,5)}
    if(king){
        val crown=listOf("6000006000006","6600066600066","6760676760676","6777677767776","6777777777776","6666666666666")
        for((y,row) in crown.withIndex())for((x,ch) in row.withIndex())if(ch!='0')put(x+5,y+1,ch.digitToInt())
    }
    return pixels
}
@Composable private fun Face(piece:Int,king:Boolean,modifier:Modifier) {
    val pixels=remember(piece,king){sprite(piece,king)}
    val palette=remember(piece){
        if(piece>0)listOf(Color.Transparent,Color(0xFFA98A00),Color(0xFFE0B900),Color(0xFFFFE31A),Color(0xFFFFF26B),Color(0xFF18160D),Color(0xFF9B6010),Color(0xFFFFC64B))
        else listOf(Color.Transparent,Color(0xFF173582),Color(0xFF2457BE),Color(0xFF4387FF),Color(0xFF80B5FF),Color(0xFF101928),Color(0xFF9B6010),Color(0xFFFFC64B))
    }
    Canvas(modifier){
        val u=size.minDimension/24f
        val ox=(size.width-24*u)/2
        val oy=(size.height-24*u)/2
        drawRect(Color.Black.copy(alpha=.20f),Offset(ox+5*u,oy+21*u),Size(14*u,2*u))
        // Horizontal runs avoid overdraw and retain crisp pixel edges at any display density.
        for(y in 0..23){
            var x=0
            while(x<24){
                val color=pixels[y*24+x];var end=x+1
                while(end<24&&pixels[y*24+end]==color)end++
                if(color!=0)drawRect(palette[color],Offset(ox+x*u,oy+y*u),Size((end-x)*u,u))
                x=end
            }
        }
    }
}
