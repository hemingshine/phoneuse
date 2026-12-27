package demo

import android.app.UiAutomation
import android.graphics.*
import android.hardware.display.VirtualDisplay
import android.os.ParcelFileDescriptor
import android.view.accessibility.AccessibilityNodeInfo as Node
import android.view.accessibility.AccessibilityWindowInfo
import kotlinx.coroutines.*

class SameApp(val pkg:String):IllegalStateException("主屏正在使用目标应用")
internal data class Screen(val window:Int,val task:Int,val nodes:List<Node>,val keyboard:Boolean,val layered:Boolean=false,
                          val items:Map<Node,Int> = emptyMap(),val slots:Map<Node,ListSlot> = emptyMap()){
    fun searchBox()=nodes.count{it.isEditable && !it.isPassword}==1

}
class PreviewOption(val screen:Bitmap){
    var selected=false
}
class Navigator(private val ui:UiAutomation,private val vd:VirtualDisplay,private val model:DeepSeek,
                private val askMove:suspend (String)->Boolean,
                private val apps:android.content.pm.PackageManager,
                val frame:()->Bitmap?,val automatic:()->Boolean,private val catalogRead:suspend(String)->Boolean,val reviewAction:suspend(String,Bitmap?)->Boolean,val askPoint:suspend (String,Bitmap,PreviewOption?)->Boolean,val authorize:suspend (String)->Boolean){
    internal val id=vd.display.displayId
    internal var requestFrame:()->Unit={}
    internal suspend fun awaitFrame():Bitmap{
        repeat(42){i->
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            frame()?.takeIf{it.width==480 && it.height==800}?.let{return it}
            if(i==6 || i==23)requestFrame()
            kotlinx.coroutines.delay(100)
        }
        throw YieldToUser("副屏刷新后仍无有效画面，未执行操作。请检查应用是否允许副屏显示")
    }
    private val owned=mutableMapOf<Target,Int>()
    private fun shell(cmd:String)=ParcelFileDescriptor.AutoCloseInputStream(ui.executeShellCommand(cmd))
        .bufferedReader().use{it.readText()}
    private fun stacks():String=shell("dumpsys activity activities").lineSequence()
        .filter{it.startsWith("Display #") || it.startsWith("  * Task{") || it.startsWith("    * Hist ")}
        .joinToString("\n")
    @Volatile var current:String?=null
        private set
    // Only query the package already bound to this foreground task.
    internal fun installedVersion(t:Target):String?{
        if(current!=t.pkg || t !in owned)return null
        return try{
            apps.getPackageInfo(t.pkg,android.content.pm.PackageManager.PackageInfoFlags.of(0L))
                .versionName?.takeIf{it.matches(Regex("[a-zA-Z0-9_.+ -]{1,48}"))}
        }catch(_:android.content.pm.PackageManager.NameNotFoundException){null}
    }
    fun onMain(pkg:String):Boolean{
        val windows=ui.windowsOnAllDisplays[0]?:error("无法确认主屏状态")
        return windows.any{it.type==AccessibilityWindowInfo.TYPE_APPLICATION &&
            it.displayId==0 && it.root?.packageName?.toString()==pkg}
    }
    fun guardTarget(){
        current?.let{if(onMain(it))throw SameApp(it)}
    }
    fun clearTarget(){current=null}
    private val created=mutableMapOf<Target,Int>()
    private val opening=mutableSetOf<Target>()
    // Screen lifetime outlasts a stopped goal. Remember identity only, never its
    // permissions or right to close a borrowed task. Recheck the stack on every launch.
    private val residents=mutableMapOf<String,Pair<Target,Int>>()
    fun newTask(){
        owned.forEach{(t,tid)->residents[t.pkg]=t to tid}
        owned.clear();created.clear();opening.clear()
    }
    private fun parked(t:Target):Int?{
        check(vd.display.isValid && id>0 && vd.display.flags and 6272==6272)
        guardTarget()
        val rows=stacks()
        val primary=rows.substringAfter("Display #0 ","").substringBefore("\nDisplay #")
        val tasks=primary.split("\n  * Task{").drop(1).filter{
            it.substringBefore("\n").contains(":"+t.pkg+" ")
        }
        if(tasks.isEmpty())return null
        val block=tasks.singleOrNull()?:error("主屏存在多个目标任务")
        val header=block.substringBefore("\n")
        val history=block.lines().drop(1).filter{it.startsWith("    * Hist ")}
        check("type=standard " in header && "U=0 " in header && "mode=fullscreen " in header &&
            "visible=false " in header && "visibleRequested=false " in header &&
            history.isNotEmpty() && history.all{" u0 "+t.pkg+"/" in it}){"请先结束主屏中的目标任务"}
        return header.substringAfter("#").substringBefore(" ").toInt()
    }
    private suspend fun reconnect(t:Target,app:String,steps:Steps){
        val parkedId=parked(t)?:return
        check(owned[t]==null || owned[t]==parkedId){"原应用任务已更换"}
        steps.perform(Operation(Kind.RESTORE,"$app · 等待移回副屏",submit={
            check(askMove(app)){"已保留主屏后台任务"}
            check(parked(t)==parkedId){"任务已变化，未移动"}
            dispatch()
            shell("am display move-stack $parkedId $id")
            waitFor(t){it.task==parkedId}
        },verify={screen->check(screen.task==parkedId && read(t)?.task==parkedId);owned[t]=parkedId}))
    }
    internal fun task(t:Target):Int?{
        check(id>0 && vd.display.isValid && vd.display.flags and 6272==6272){"副屏失效"}
        if(onMain(t.pkg))throw SameApp(t.pkg)
        val tasks=stacks()
        check("Display #0 " in tasks){"无法确认任务归属"}
        var d=-1
        val ids=mutableSetOf<Int>()
        for(line in tasks.lineSequence()){
            if(line.startsWith("Display #"))d=line.substringAfter("#").substringBefore(" ").toInt()
            if(line.startsWith("  * Task{") && ":"+t.pkg+" " in line){
                if(d!=id){
                    if(onMain(t.pkg))throw SameApp(t.pkg)
                    throw YieldToUser("目标在其他屏幕，请返回控制台恢复")
                }
                ids.add(line.substringAfter("#").substringBefore(" ").toInt())
            }
        }
        check(ids.size<=1){"存在多个任务"}
        val current=ids.singleOrNull()
        if(t in owned)check(current==owned[t]){"目标任务已变化"}
        return current
    }
    internal fun read(t:Target,windowOnly:Boolean=false):Screen?{
        val tid=task(t)?:return null
        val all=ui.windowsOnAllDisplays
        val windows=all[id]?:return null
        // An app dialog can overlay its own activity. Never operate through a foreign top window.
        val w=windows.filter{it.type!=AccessibilityWindowInfo.TYPE_INPUT_METHOD}
            .maxByOrNull{it.layer}?:return null
        if(w.type!=AccessibilityWindowInfo.TYPE_APPLICATION)return null
        if(w.displayId!=id)return null
        val root=w.root?:return null
        if(!root.refresh()||root.packageName.toString()!=t.pkg)return null
        val nodes=mutableListOf<Node>()
        // Item IDs are local to this tree. Never persist them or compare them across reads.
        val items=mutableMapOf<Node,Int>()
        val slots=mutableMapOf<Node,ListSlot>()
        var nextItem=0
        fun visit(n:Node,depth:Int,item:Int?=null,slot:ListSlot?=null){
            if(depth>36 || nodes.size>=600 || n.windowId!=w.id || n.packageName.toString()!=t.pkg)return
            if(n.isVisibleToUser){
                nodes.add(n)
                if(item!=null)items[n]=item
                if(slot!=null)slots[n]=slot
            }
            if(n.childCount==0)return
            val type=n.className?.toString()?.substringAfterLast('.')
            // A pager also reports a collection. Treating its entire page as a
            // card can incorrectly attach an unrelated switch to a visible title.
            val list=when(type){
                "ViewPager","ViewPager2"->false
                "RecyclerView","ListView","GridView"->true
                else->n.collectionInfo!=null && n.childCount>1
            }
            val container=if(list && n.isVisibleToUser && n.isEnabled && n.isScrollable &&
                n.collectionInfo?.columnCount?.let{it<=1}!=false &&
                Rect().also{n.getBoundsInScreen(it)}.let{it.height()>=180 && it.width()>=200}){
                val actions=n.actionList
                val up=Node.AccessibilityAction.ACTION_SCROLL_UP in actions
                val down=Node.AccessibilityAction.ACTION_SCROLL_DOWN in actions
                val vertical=up || down
                val horizontal=Node.AccessibilityAction.ACTION_SCROLL_LEFT in actions || Node.AccessibilityAction.ACTION_SCROLL_RIGHT in actions
                if(horizontal && !vertical)null else ListSlot(n.viewIdResourceName?:type.orEmpty(),null,
                    n.collectionInfo?.rowCount?.takeIf{it>0},up || !vertical && Node.AccessibilityAction.ACTION_SCROLL_BACKWARD in actions,
                    down || !vertical && Node.AccessibilityAction.ACTION_SCROLL_FORWARD in actions)
            }else null
            repeat(n.childCount){
                val child=n.getChild(it)?:return@repeat
                val childSlot=if(!list)slot else container?.copy(position=child.collectionItemInfo?.rowIndex?.takeIf{p->p>=0})
                visit(child,depth+1,if(list)++nextItem else item,childSlot)
            }
        }
        if(!windowOnly)visit(root,0)
        return Screen(w.id,tid,nodes,windows.any{it.type==AccessibilityWindowInfo.TYPE_INPUT_METHOD && it.displayId==id},
            windows.count{it.type==AccessibilityWindowInfo.TYPE_APPLICATION}>1,items,slots)
    }
    private suspend fun waitFor(t:Target,ok:(Screen)->Boolean):Screen{
        repeat(26){
            delay(230)
            val s=read(t)
            if(s!=null && ok(s))return s
        }
        error("未确认目标页面，未重试点击")
    }
    internal fun bind(t:Target,tid:Int){
        check(owned.getOrPut(t){tid}==tid)
        if(opening.remove(t))created[t]=tid
    }
    internal fun canLaunch(t:Target):Boolean{
        val windows=ui.windowsOnAllDisplays[id].orEmpty().filter{it.type!=AccessibilityWindowInfo.TYPE_INPUT_METHOD}
        if(windows.isEmpty())return true
        val w=windows.singleOrNull()?:return false
        if(w.type!=AccessibilityWindowInfo.TYPE_APPLICATION || w.displayId!=id)return false
        val pkg=w.root?.packageName?.toString()?:return false
        if(pkg==t.pkg)return false
        val (previous,tid)=owned.entries.firstOrNull{it.key.pkg==pkg}?.toPair()?:residents[pkg]?:return false
        return !onMain(pkg) && privateStack(previous,tid)
    }
    internal fun launch(t:Target,tid:Int?):Boolean{
        check(current==t.pkg && task(t)==tid && canLaunch(t)){"任务归属变化"}
        guardTarget()
        check(Registry(apps).target(t.component)==t){"启动入口发生变化"}
        if(tid==null)opening.add(t)
        val ok="Status: ok" in shell("am start -W --display $id -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n "+t.component)
        if(ok)task(t)?.let{residents[t.pkg]=t to it}
        return ok
    }
    internal fun gesture(t:Target,s:Screen,cmd:String):Boolean{
        check(cmd=="keyevent BACK" || Regex("""tap \d+ \d+|swipe \d+ \d+ \d+ \d+ (380|620)""").matches(cmd))
        // The caller already rebound the target. Check the live top window again
        // immediately before injection, without traversing a second full tree.
        check(current==t.pkg && read(t,windowOnly=true)?.let{
            it.task==s.task && it.window==s.window && it.layered==s.layered && it.keyboard==s.keyboard
        }==true)
        guardTarget()
        return shell("input -d $id $cmd").isBlank()
    }
    suspend fun rollback(goal:String,memory:TaskMemory,steps:Steps){
        val index=memory.loop.completed
        val stage=memory.stages[index]
        val t=Registry(apps).target(stage.app)
        current=t.pkg
        val data=memory.collections.getValue(index)
        check(memory.loop.pending==null && !data.submitted && data.undo!=null)
        val operation=checkNotNull(data.undo)
        data.undo=null
        steps.perform(operation)
        memory.loop.log("UNDO TYPE 已核验恢复原输入，未撤销搜索建议")
        memory.loop.save(memory.loop.snapshot())
        throw YieldToUser("已恢复原输入，继续将重新规划")
    }
    suspend fun chain(goal:String,steps:Steps,memory:TaskMemory):String{
        memory.loop.save(memory.loop.snapshot())
        val registry=Registry(apps)
        if(memory.stages.isEmpty()){
            try{
                val times=AlarmTime.choices(goal)
                if(times.size>1 && memory.loop.alarmAnswer !in times)
                    memory.loop.askUser(ALARM_QUESTION,times)
                val clock=times.singleOrNull()?:memory.loop.alarmAnswer.takeIf{it in times}.orEmpty()
                memory.stages=steps.perform(Operation(Kind.PLAN,"确定阶段目标和完成标准",submit={
                    registry.compile(goal,model,memory.loop.decisionHistory()+
                        (if(clock.isNotEmpty())"\n用户指定的闹钟时间 "+clock else ""),catalogRead,authorize).map{stage->
                        if(stage.interactive && "闹钟" in stage.source){
                            val stageClock=AlarmTime.choices(stage.source).singleOrNull()
                                ?: clock.takeIf{it.isNotEmpty()}
                                ?: AlarmTime.choices(stage.objective).singleOrNull().orEmpty()
                            if(stageClock.isNotEmpty())stage.copy(alarmTime=stageClock) else stage
                        } else stage
                    }
                },verify={check(it.isNotEmpty()){"当前工具无法完成该请求"}}))
            }catch(e:NeedDetails){
                if(e.boundary)throw e
                memory.loop.askUser(e.message?:"请补充目标",e.options)
            }
        }
        val stages=memory.stages
        val loop=ToolLoop(model)
        memory.loop.save(memory.loop.snapshot())
        val state=memory.loop
        while(state.completed<stages.size){
            val index=state.completed
            val stage=stages[index]
            val t=registry.target(stage.app)
            current=t.pkg
            val app=t.label
            val prefix="${index+1}/${stages.size} $app"
            steps.perform(Operation(Kind.CHECK,"$prefix · 核对应用归属",submit={
                guardTarget()
            },verify={}))
            (state.pending?.revision as? Receipt)?.let{proof->
                check(proof.scope==t.pkg && (parked(t)?:task(t))==proof.task){"原任务不可核验，未重放"}
            }
            reconnect(t,app,steps)
            val data=memory.collections.getOrPut(index){CollectionRun(stage)}
            check(data.goal==stage)

            state.objective=prefix
            state.remaining=stages.drop(index+1).joinToString(" → "){
                when{it.interactive->"页面交互";it.tab->"导航标签";it.search->"搜索";it.query.isNotEmpty()->"查找";else->"打开"}
            }
            if(stage.interactive){
                state.board.begin(stage.criteria.ifEmpty{listOf(Criterion(stage.success.ifBlank{stage.objective.ifBlank{stage.query}}))},stage.alarmTime)
                state.save(state.snapshot())
                ScreenLoop(this,t,model,stage.query,stage.objective,stage.success,stage.strategy).run(state,steps,prefix)
            }else{
                val port=if(stage.search)MobileTools(this,t,stage,data)
                    else InspectTools(this,t,stage,data)
                try{
                    loop.run(port,state,steps,prefix)
                }catch(e:AdapterUnavailable){
                    val next=pageContinuation(stage,t,state.pending!=null,data.submitted)
                        ?:throw YieldToUser(e.message+"，当前阶段不能安全切换，请核对页面")
                    guardTarget()
                    if(read(t)==null)throw YieldToUser("未确认当前窗口归属，未切换操作方式")
                    if(!authorize("$app · ${e.message}，是否在当前页面继续原检索任务？需要授权发送当前页面内容和截图；不重放已提交的请求。"))
                        throw YieldToUser("未切换到页面操作")
                    currentCoroutineContext().ensureActive()
                    guardTarget()
                    memory.stages=memory.stages.toMutableList().apply{this[index]=next}
                    memory.collections[index]=CollectionRun(next)
                    state.log("ROUTE 专用控件不可用，已同意从现场继续，不重复已完成步骤")
                    state.save(state.snapshot())
                    return chain(goal,steps,memory)
                }
            }
        }
        return if(state.partial)"仅完成部分目标" else "已完成全部目标"
    }
    // Actual same-app activity count is independent of a changing video or feed.
    // It does not prove what an in-app router or a custom BACK handler will do.
    internal fun layerEvidence(t:Target,tid:Int):String{
        val block=stacks().substringAfter("Display #$id ","").substringBefore("\nDisplay #")
            .split("\n  * Task{").drop(1).singleOrNull{"#$tid type=standard " in it.substringBefore("\n")}?:return ""
        val layers=block.lines().filter{it.startsWith("    * Hist ")}
        if(layers.isEmpty() || layers.any{" u0 "+t.pkg+"/" !in it})return ""
        return "系统观察：本应用任务栈内有 ${layers.size} 个 Activity，不代表应用内部页面层数或返回目的地。"
    }
    // Never remove a borrowed task, another display's task, or a mixed activity stack.
    private fun privateStack(t:Target,tid:Int):Boolean{
        val rows=stacks()
        val block=rows.substringAfter("Display #$id ","").substringBefore("\nDisplay #")
            .split("\n  * Task{").drop(1).singleOrNull{
                val header=it.substringBefore("\n")
                "#$tid type=standard " in header && ":"+t.pkg+" " in header && "U=0 " in header
            }?:return false
        val activities=block.lines().filter{it.startsWith("    * Hist ")}
        return activities.isNotEmpty() && activities.all{" u0 "+t.pkg+"/" in it}
    }
    // Called only after the writer and its watcher have stopped. Never start a new
    // activity or fall back to the most recent task when identity is uncertain.
    internal suspend fun handoff(pkg:String,guard:()->Unit):Boolean{
        if(current!=pkg)return false
        val pair=owned.entries.singleOrNull{it.key.pkg==pkg}?.toPair()?:residents[pkg]?:return false
        val (t,tid)=pair
        if(tid<=0 || !privateStack(t,tid) || read(t)?.task!=tid || onMain(pkg))return false
        currentCoroutineContext().ensureActive()
        guard()
        shell("am display move-stack $tid 0")
        repeat(18){
            delay(120)
            val primary=stacks().substringAfter("Display #0 ","").substringBefore("\nDisplay #")
            val moved=primary.lineSequence().any{
                it.startsWith("  * Task{") && "#$tid type=standard " in it && ":$pkg " in it && "U=0 " in it
            }
            if(moved){
                owned.remove(t);created.remove(t);opening.remove(t);residents.remove(pkg)
                if(onMain(pkg))return true
            }
        }
        return false
    }
    internal suspend fun setupOfflinePad(){
        val t=Target("dev.phoneuse.v2.pad","demo.Pad","测试便签 V2")
        check(current==null && emptyDisplay() && task(t)==null)
        val pad=PadPort(ui,vd)
        pad.launch()
        val s=waitFor(t){runCatching{pad.observe().task==it.task}.getOrDefault(false)}
        current=t.pkg
        bind(t,s.task)
    }
    suspend fun cleanup(steps:Steps):String{
        current=null
        val left=owned.size-created.size
        for((t,tid) in created.toList().asReversed()){
            current=t.pkg
            steps.perform(Operation(Kind.RESTORE,"关闭副屏中的"+t.label,submit={
                if(privateStack(t,tid)){
                    dispatch()
                    shell("am stack remove $tid")
                    delay(180)
                }
            },verify={
                var polls=0
                while(!taskGone(t,tid) && ++polls<12)delay(220)
                check(taskGone(t,tid)){"未确认副屏应用已关闭"}
                created.remove(t);owned.remove(t);residents.remove(t.pkg)
            }))
        }
        current=null
        return if(left>0)"已保留原有应用任务。" else ""
    }
    internal suspend fun abandon():Boolean{
        current=null
        if(id<=0)return false
        for((t,tid) in owned.toList().asReversed()){
            if(t !in created && tid>0 && privateStack(t,tid) && !onMain(t.pkg)){
                shell("am display move-stack $tid 0")
            }
        }
        val toRemove=(created.toList()+residents.values.toList()).distinctBy{it.second}
        for((t,tid) in toRemove.asReversed()){
            if(tid>0 && privateStack(t,tid)){
                shell("am stack remove $tid")
                var polls=0
                while(!taskGone(t,tid) && ++polls<10)delay(150)
            }
        }
        if(!emptyDisplay()){
            val displayBlock=stacks().substringAfter("Display #$id ","").substringBefore("\nDisplay #")
            for(line in displayBlock.lineSequence()){
                if(line.startsWith("  * Task{") && "type=standard " in line && "U=0 " in line){
                    val tid=line.substringAfter("#").substringBefore(" ").toIntOrNull()?:continue
                    shell("am stack remove $tid")
                }
            }
        }
        owned.clear();created.clear();opening.clear();residents.clear()
        return awaitVacant()
    }
    internal suspend fun awaitVacant():Boolean{
        repeat(10){
            delay(125)
            val vacant=runCatching{emptyDisplay()}.getOrDefault(false)
            if(vacant)return true
        }
        return false
    }
    fun emptyDisplay():Boolean{
        val rows=stacks()
        return "Display #$id " in rows && "  * Task{" !in rows.substringAfter("Display #$id ").substringBefore("\nDisplay #") &&
            ui.windowsOnAllDisplays[id].orEmpty().none{it.type==AccessibilityWindowInfo.TYPE_APPLICATION}
    }
    private fun taskGone(t:Target,tid:Int)=stacks().let{rows->
        "Display #$id " in rows && rows.lineSequence().none{it.startsWith("  * Task{") && "#$tid " in it && t.pkg in it}
    }
}
