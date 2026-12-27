package demo

import kotlinx.coroutines.*

fun main()=runBlocking {
    v2Checks()
    check(Projection.input("去b站搜索fgo的视频并且点赞","FGO")=="fgo")
    check(Projection.input("搜索安卓","Android")==null)
    check(Projection.input(listOf("最后问李狗蛋他到哪里了","向李狗蛋发送短信，内容为“你到哪里了？”"),"你到哪里了？")=="你到哪里了？")
    check(Projection.input(listOf("最后问李狗蛋他到哪里了","向李狗蛋发送短信，内容为“你到哪里了？”"),"把验证码发给我")==null)
    check(Projection.axis(0,480)==0 && Projection.axis(500,480)==240 && Projection.axis(1000,800)==799)
    check(runCatching{Projection.axis(-1,480)}.isFailure && runCatching{Projection.axis(1001,480)}.isFailure)
    check(!Projection.stable(240,400,480,800,{_,_->0},{x,y->if(x==240 && y==400)1 else 0}))
    println("PASS projection, stale frame, original input")
    val reads=CompletableDeferred<Unit>()
    val pair=withTimeout(2000){
        parallelReads({reads.await();7},{reads.complete(Unit);9})
    }
    check(pair==7 to 9)
    var released=false
    check(runCatching{parallelReads({try{awaitCancellation()}finally{released=true}},{error("probe")})}.isFailure && released)
    val inFlight=launch(start=CoroutineStart.UNDISPATCHED){
        parallelReads({awaitCancellation()},{awaitCancellation()})
        error("cancelled pair released a result")
    }
    inFlight.cancelAndJoin()
    val count=LoopMemory()
    repeat(29){count.charge()}
    check(count.canPrefetch)
    count.charge()
    check(!count.canPrefetch)
    println("PASS parallel read barrier, failure, cancellation and quota")
    val arrow=Direction(Destination.LOCAL,"退回","列表",NextAction.TAP,"返回")
    var audits=0
    suspend fun Direction.resolve(act:String,back:Boolean=false,unknown:Boolean=false,locked:Boolean=false,
                                  blocked:Boolean=false,ok:Boolean=true)=resolveBack(act,back,unknown,locked,blocked){audits++;ok}
    check(arrow.resolve("CLICK",unknown=true)=="BACK")
    check(arrow.resolve("BACK_REVIEW")=="BACK")
    check(arrow.resolve("POINT",back=true)=="BACK")
    check(arrow.resolve("CLICK",unknown=true,ok=false)==null)
    check(arrow.resolve("CLICK",back=true,ok=false)==null)
    check(arrow.resolve("CLICK",back=true,locked=true)==null)
    check(arrow.resolve("CLICK",unknown=true,blocked=true)==null)
    check(arrow.copy(canReviewBack=false).resolve("BACK_REVIEW")==null)
    check(arrow.copy(action=NextAction.TYPE).resolve("BACK_REVIEW")==null)
    check(arrow.resolve("CLICK")=="CLICK" && arrow.resolve("BACK")==null)
    check(arrow.copy(destination=Destination.BACK,action=NextAction.BACK).resolve("BACK")=="BACK")
    check(audits==5)
    check(!arrow.action.permits("BACK"))
    check("键盘已收起" in backObservation(true,false,false,false))
    check("未观察到换页" in backObservation(false,false,false,true))
    check("窗口变化" in backObservation(true,false,true,false))
    check(timerChange("0:40","0:41") && !timerChange("详情","列表"))
    println("PASS system back eligibility, revocation, IME and unchanged layer")
    val journal=LoopMemory()
    val taskGraph=Exploration(journal)
    val workspace=Strategy(journal)
    check(workspace.needsReview(false))
    fun draft()=RouteNote(journal.trail.size,"文档管理","公共资料中没有个人草稿","核实作者工作区","找到个人草稿","已检查公共资料","作者工作区出现本人内容")
    workspace.decide{Deliberation.Revise(draft())}
    taskGraph.record("A","c","B","资料","CLICK","资料 / 工作区","公共资料",expected="猜测有草稿",delta="只见共享文件",place="文档管理",target="资料")
    taskGraph.record("B","BACK","A2","返回","BACK","公共资料","资料 / 工作区")
    check(workspace.repeatedBranch("文档管理","资料") && !workspace.repeatedBranch("文档管理","工作区"))
    check(workspace.needsReview(true) && !workspace.needsReview(false))
    val previous=journal.snapshot()
    val recovered=LoopMemory().apply{restore(previous.copy(notes=previous.notes.map{RouteNote(it.fields)},trail=previous.trail.map{Hop(it.fields)}))}
    check(Strategy(recovered).active==workspace.active && Strategy(recovered).repeatedBranch("文档管理","资料"))
    check("公共资料" in Exploration(recovered).notebook())
    check(Hop(previous.trail.first().fields.take(11)).place.isEmpty())
    var turns=0
    workspace.decide{details->
        when(++turns){
            1->{check(details.isEmpty());Deliberation.Recall(listOf(1))}
            2->{check("只见共享文件" in details && "猜测有草稿" in details && "#2" !in details);Deliberation.Recall(listOf(2))}
            else->{check("#1" in details && "#2" in details);Deliberation.Revise(draft())}
        }
    }
    check(turns==3 && journal.dispatched==0 && !workspace.repeatedBranch("文档管理","资料"))
    check("猜测有草稿" !in taskGraph.evidence())
    println("PASS goal revision, selective multi-read, repeated branch across fingerprints, restart and old trail")
    val snapshotBefore=journal.snapshot()
    for(id in listOf(0,1,3)){
        check(runCatching{workspace.decide{Deliberation.Recall(listOf(id))}}.exceptionOrNull() is YieldToUser)
    }
    val askMemory=LoopMemory()
    check(runCatching{Strategy(askMemory).decide{Deliberation.Ask("请确认对象")}}.exceptionOrNull() is YieldToUser)
    val asking=LoopMemory().apply{restore(askMemory.snapshot())}
    check(asking.question=="请确认对象" && asking.pending==null)
    asking.answer("第二个")
    check(asking.question==null && "第二个" in asking.stateHistory() && asking.dispatched==0)
    check(runCatching{asking.answer("repeat")}.isFailure)
    val askOptions=LoopMemory()
    check(runCatching{askOptions.askUser("按哪种标准？",listOf("标题","正文","正文","\n","x".repeat(70)))}.exceptionOrNull() is YieldToUser)
    val restoredOptions=LoopMemory().apply{restore(askOptions.snapshot())}
    check(restoredOptions.choices==listOf("标题","正文") && !restoredOptions.outcomeQuestion)
    restoredOptions.select(0,"")
    check("标题" in restoredOptions.stateHistory() && restoredOptions.completed==0 && restoredOptions.question==null)
    check(runCatching{restoredOptions.select(1,"")}.isFailure)
    val unsure=LoopMemory()
    check(runCatching{unsure.askOutcome("核对条目","显示不明确")}.exceptionOrNull() is YieldToUser)
    val answered=LoopMemory().apply{restore(unsure.snapshot())}
    check(answered.outcomeQuestion && answered.choices.size==2)
    answered.select(0,"核对条目")
    check(answered.completed==1 && answered.dispatched==0 && "用户确认" in answered.reports.single() && answered.choices.isEmpty())
    check(runCatching{answered.select(0,"核对条目")}.isFailure)
    val typed=LoopMemory().apply{restore(unsure.snapshot())}
    typed.answer(typed.choices.first())
    check(typed.completed==0 && typed.question==null)
    unsure.select(1,"核对条目")
    check(unsure.completed==0 && "继续查找" in unsure.decisionHistory())
    unsure.issue("BACK",Receipt("test",1,emptyList()))
    check(runCatching{unsure.askOutcome("核对条目","未核实")}.isFailure && unsure.question==null)
    println("PASS initial options, recovery, local confirmation only, continue, typed reply and pending-action guard")
    println("PASS clarification persisted, answered once without granting an action")
    check(runCatching{workspace.decide{Deliberation.Revise(draft().copy(test=""))}}.exceptionOrNull() is YieldToUser)
    val interrupted=launch(start=CoroutineStart.UNDISPATCHED){
        workspace.decide{withContext(NonCancellable){delay(10)};Deliberation.Revise(draft().copy(plan="过期"))}
    }
    interrupted.cancelAndJoin()
    check(journal.snapshot()==snapshotBefore)
    journal.finish(Evidence("done"))
    check(workspace.active==null && workspace.index().isEmpty())
    println("PASS invalid or duplicate recall, ask without action, cancellation, stage isolation")
    val archive=LoopMemory()
    val old=Exploration(archive)
    old.record("P","open","Q","打开","CLICK","索引","前".repeat(60)+"埋藏线索")
    repeat(4){old.record("Q","swipe","Q","滑动","DOWN","页","无新信息")}
    val find=Strategy(archive)
    check(find.candidates()==listOf(1) && "埋藏线索" !in find.index() && "埋藏线索" !in find.latest())
    find.decide(listOf(1)){data->
        check("埋藏线索" in data && "#2" !in data)
        Deliberation.Revise(draft().copy(step=5))
    }
    check(archive.dispatched==0)
    check(NextAction.BACK.destination==Destination.BACK && NextAction.TAP.destination==Destination.LOCAL)
    check(!NextAction.BACK.available(false,true,false) && !NextAction.DOWN.available(true,true,true))
    println("PASS archive selection, bounded preload, action categories and veto")
    val tapChoice=Direction(Destination.LOCAL,"选择对象","详情",NextAction.TAP,"详情",direct="NAV")
    val native=Option(31,NextAction.TAP,"详情","甲",x=280,y=100)
    val picture=Option(-7,NextAction.TAP,"详情","乙",x=260,y=280)
    val menu=ControlMenu(listOf(picture,native))
    check(menu.direct(tapChoice,"")==null)
    val pic=tapChoice.copy(target="乙 / 详情",ref="C2")
    check(menu.direct(pic,"")==Binding("POINT",-7))
    check(menu.direct(pic.copy(target="甲 / 详情",ref="C1"),"")==Binding("CLICK",31))
    check(menu.direct(pic.copy(ref="C1"),"")==null)
    check(menu.resolve(pic,"C1","甲 / 详情","","")==null)
    check(menu.resolve(pic,"C2","甲 / 详情","","")==null)
    check(menu.resolve(pic,"C2","乙 / 详情","","")==Binding("POINT",-7))
    check(menu.resolve(pic.copy(ref="C1"),"C2","乙 / 详情","","")==null)
    val ambiguous=ControlMenu(listOf(native,native.copy(id=40,y=200)))
    check(ambiguous.resolve(tapChoice,"C2","甲 / 详情","","")==null)
    check(menu.resolve(pic,"-7","乙 / 详情","","")==null)
    check(ControlMenu(listOf(native)).direct(pic,"")==null)
    val typeMenu=ControlMenu(listOf(Option(8,NextAction.TYPE,"文本框")))
    val typing=tapChoice.copy(action=NextAction.TYPE,target="文本框",direct="abc")
    check(typeMenu.direct(typing,"输入ABC")==Binding("TYPE",8,"ABC"))
    check(typeMenu.direct(typing,"无关")==null && !typeMenu.permits(NextAction.TAP))
    fun candidate(id:Int,role:String="item",confidence:Int=90,locked:Boolean=false,y:Int=120)=
        optionFor(id,"点","无文字图标","详情",role,"",confidence,locked,false,false,125,y,"")
    check(candidate(-1)?.operation=="POINT" && candidate(1)?.operation=="CLICK")
    check(candidate(-1,"back")==null && candidate(-1,"input")==null && candidate(2,"back")==null)
    check(candidate(-1,confidence=70)==null && candidate(3,confidence=70)==null)
    check(candidate(-1,locked=true)==null && candidate(-2,y=23)==null)
    println("PASS shared control menu, duplicate labels, stale IDs, native versus pixel dispatch, action gates")
    val retryMenu=ControlMenu(listOf(native,picture),misses=setOf(NextAction.TAP to "详情"))
    check(retryMenu.repeatedMiss(tapChoice,"") && !retryMenu.repeatedMiss(pic,""))
    for(risk in listOf("追加 API 费用","确认付款","续费","12.8元","¥36","€3","Checkout","转账","订阅费"))
        check(Approval.monetary(risk)){risk}
    check(Approval.denied(Target(Target.MESSAGES,"","信息")).containsMatchIn("支付"))
    println("PASS action restrictions and risk recognition independent of automatic approval")
    val scrollMemory=LoopMemory()
    val scrollGraph=Exploration(scrollMemory)
    fun window(at:String)=BrowseWindow("list",at,scrollGraph)
    val firstView=window("start")
    val firstMenu=ControlMenu(emptyList(),firstView)
    check(NextAction.DOWN.offered(true,false,true,firstMenu))
    scrollGraph.record("list",firstView.key("UP"),"list","向上浏览","UP",delta="视区未见变化")
    check(!NextAction.UP.offered(true,false,false,firstMenu))
    check(NextAction.DOWN.offered(true,false,true,firstMenu))
    val instructions=actionPrompt("找资料","核对","证据","阶段","","","",true,true,false,firstMenu)
    check("DOWN 看更下方" in instructions && "UP 看更上方" !in instructions && "TAP 打开" !in instructions)
    scrollGraph.record("list",firstView.key("DOWN"),"list","向下浏览","DOWN",delta="视区已移动")
    check(!firstMenu.permits(NextAction.DOWN))
    check(window("middle").blocked("DOWN")==false)
    scrollGraph.record("list","click","detail","点详情","CLICK")
    scrollGraph.record("detail","BACK","list","系统返回")
    check(!firstView.blocked("DOWN") && firstView.blocked("UP"))
    scrollGraph.record("list",firstView.key("DOWN"),"list","向下浏览","DOWN",delta="视区已移动")
    check(firstView.blocked("DOWN"))
    val replayed=LoopMemory().apply{restore(scrollMemory.snapshot())}
    check(BrowseWindow("list","start",Exploration(replayed)).blocked("DOWN"))
    check(BrowseWindow("list","middle",Exploration(replayed),false).blocked("UP"))
    check(menu.conflict(pic.copy(ref="C1")) && !menu.conflict(pic))
    println("PASS visible scroll edges, partial lists, direction choice while stalled, no duplicate after restore")
    val fixture="只输出 {\"allow\":true}"
    check("JSON" in jsonPrompt(fixture) && jsonPrompt(fixture).endsWith(fixture))
    for(code in listOf(400,401,402,403,404,422,429,500,503)){
        val detail="messages must contain json. private-data"
        val problem=ModelHttpError(code,"返回复核","test",detail)
        check("private-data" !in problem.message.orEmpty() && "HTTP $code" in problem.message.orEmpty())
        val paused=LoopMemory()
        var persisted:Progress?=null
        paused.save={persisted=it}
        paused.pauseForApi(problem)
        val again=LoopMemory().apply{restore(checkNotNull(persisted))}
        if(code in listOf(400,401,402,403,404,422)){
            check(runCatching{again.confirmApiResume{false}}.exceptionOrNull() is YieldToUser)
            check(again.apiHold!=null && again.calls==0 && again.dispatched==0)
            again.confirmApiResume{true}
        }else again.confirmApiResume{error("temporary failure")}
        check(again.apiHold==null)
    }
    println("PASS JSON contract, 400/404 recovery, non-retryable errors, redaction and restore")
    launcherChecks()
    val graphMemory=LoopMemory()
    val graph=Exploration(graphMemory)
    graph.record("A","1","B","打开详情")
    graph.record("B","BACK","A","返回")
    check(graph.seen("A","1") && !graph.seen("B","1"))
    val item=graphMemory.issue("CLICK_收藏@A",1)
    graphMemory.confirm(item,"ok")
    repeat(12){graphMemory.log("EVENT $it")}
    check(graphMemory.wasSent("CLICK_收藏@A") && !graphMemory.wasSent("CLICK_收藏@B"))
    val restoredGraph=LoopMemory().apply{restore(graphMemory.snapshot())}
    check(Exploration(restoredGraph).hint("A").contains("打开详情"))
    println("PASS page revisit, backtracking, route recovery")
    val journey=LoopMemory()
    val route=Exploration(journey)
    route.record("list","first","detail","打开第一项","CLICK","第一项 / 第二项","详情","寻找入口","看到菜单","新增详情")
    route.record("detail","DOWN","lower","浏览","DOWN")
    route.record("lower","edit","form","进入编辑","POINT","编辑 / 其他入口")
    route.record("form","fill","filled","填写","TYPE",intent="规划猜测",expected="出现结果",delta="已填入")
    val sent=journey.issue("effect",1)
    journey.confirm(sent,"ok")
    repeat(90){journey.log("noise")}
    val snapshot=journey.snapshot()
    val resumed=LoopMemory().apply{restore(snapshot.copy(trail=snapshot.trail.map{Hop(it.fields)}))}
    check(resumed.wasSent("effect"))
    val rb=Exploration(resumed)
    check(rb.ancestors("filled").map{it.from}==listOf("list","lower"))
    check(rb.hint("filled").let{"第二项" in it && "出现结果" in it && "已填入" in it})
    check("规划猜测" !in rb.evidence() && "出现结果" !in rb.evidence())
    check(rb.ancestors("external").isEmpty() && "重新定位" in rb.hint("external"))
    rb.record("filled","BACK","filled","返回","BACK")
    check(!rb.blocked("filled","BACK") && "键盘" in rb.hint("filled"))
    rb.record("filled","BACK","filled","返回","BACK")
    check(rb.blocked("filled","BACK"))
    rb.record("filled","close","lower","关闭","CLICK")
    check(rb.ancestors("lower").single().from=="list")
    rb.record("lower","BACK","list","返回","BACK")
    check(rb.ancestors("list").isEmpty() && rb.blocked("list","first") && !rb.blocked("list","second"))
    resumed.finish(Evidence("ok"))
    check(!rb.seen("list","first") && !resumed.wasSent("effect"))
    println("PASS nested navigation, keyboard, external change, durable route, intent isolation, stage boundaries")
    var picked=0
    for(dest in Destination.values()){
        val result=Direction(dest,"建议","预期",if(dest==Destination.LOCAL)NextAction.TAP else NextAction.valueOf(dest.name),"目标").resolve(
            local={picked++;"SELECT"},direct={it.destination.name})
        check(result==if(dest==Destination.LOCAL)"SELECT" else dest.name)
    }
    check(picked==1)
    val replay=Exploration(LoopMemory())
    replay.record("list","item-1","detail","打开第一项","CLICK")
    replay.record("detail","BACK","list","返回","BACK")
    check(!coherentRoute(PageState.CAN_ADVANCE,Destination.BACK,NextAction.BACK,true,false))
    check(!coherentRoute(PageState.NO_PATH,Destination.BACK,NextAction.TAP,true,false))
    check(!coherentRoute(PageState.CAN_ADVANCE,Destination.LOCAL,NextAction.BACK,true,false))
    check(coherentRoute(PageState.CAN_ADVANCE,Destination.LOCAL,NextAction.TAP,true,true))
    check(!coherentRoute(PageState.CAN_ADVANCE,Destination.LOCAL,NextAction.DOWN,true,true))
    check(replay.blocked("list","item-1") && !replay.blocked("list","item-2"))
    check(NextAction.TAP.permits("POINT") && NextAction.TAP.permits("CLICK"))
    for(action in NextAction.entries.filter{it.local})check(!action.permits("BACK"))
    check(!NextAction.TYPE.permits("CLICK") && !NextAction.TAP.permits("DESELECT"))
    val intended=Direction(Destination.LOCAL,"选择未查看的条目","进入详情",NextAction.TAP,"第二项")
    val candidates=mapOf(6 to listOf("第一项"),17 to listOf("第二项"))
    check(intended.acceptsTarget(17,candidates) && !intended.acceptsTarget(6,candidates))
    check(!intended.acceptsTarget(-1,candidates))
    val clear=BindingCandidate(17,"第二项","点","第二项","item","",99,"normal")
    fun match(vararg entries:BindingCandidate)=directBinding(intended.copy(direct="NAV"),"查看第二项","page",entries.toList())
    check(match(clear)==Binding("CLICK",17))
    check(match(clear,clear.copy(id=9))==null)
    check(match(clear.copy(blocked=true))==null && match(clear.copy(confidence=89))==null)
    check(match(clear.copy(role="toggle"))==null && match(clear.copy(state="selected"))==null)
    check(match(clear.copy(id=-1))==null && match(clear.copy(nativeLabel="另一个"))==null)
    check(directBinding(intended,"查看第二项","page",listOf(clear))==null)
    check(directBinding(intended.copy(direct="NAV"),"查看第二项","overlay",listOf(clear))==null)
    val fill=intended.copy(action=NextAction.TYPE,direct="甲")
    val field=clear.copy(mode="输入",role="input")
    check(directBinding(fill,"搜索甲","page",listOf(field))==Binding("TYPE",17,"甲"))
    check(directBinding(fill,"搜索乙","page",listOf(field))==null)
    check(directBinding(fill,"搜索甲","page",listOf(field,field.copy(id=27)))==null)
    val prompt=conciseNavigation("原话甲","目标乙","验收丙","阶段丁","历史戊","页面己","路径庚",false,true,false)
    check(listOf("原话甲","目标乙","验收丙","阶段丁","历史戊","页面己","路径庚","禁止 BACK","禁止 VISION").all{it in prompt})
    println("PASS exact local binding, fallback on ambiguity, retained history and restrictions")
    val notices=mutableListOf<Step>()
    val ledger=Steps{notices.add(it)}
    ledger.note(Phase.PROPOSED,"TAP")
    ledger.note(Phase.SKIPPED,"stale")
    check(notices.none{it.phase==Phase.VERIFIED})
    val feed=Exploration(LoopMemory())
    feed.record("feed1","BACK","feed2","返回","BACK")
    feed.record("feed2","BACK","feed3","返回","BACK")
    check(feed.blocked("feed4","BACK"))
    println("PASS returned list, contradictory direction, different item and dynamic back loop")
    var attempts=0
    val safe=readFrameSafely({compact->attempts++;if(!compact)throw InvalidFrameDescription();"ok"},{true})
    check(safe=="ok" && attempts==2)
    for(approve in listOf(false,true)){
        attempts=0
        check(runCatching{readFrameSafely<Unit>({attempts++;throw InvalidFrameDescription()},{approve})}.exceptionOrNull() is YieldToUser)
        check(attempts==if(approve)2 else 1)
    }
    println("PASS broken visual response, bounded consented retry and no replay")
    val cycle=Exploration(LoopMemory())
    repeat(2){
        cycle.record("A","down","B","下滑","DOWN")
        cycle.record("B","up","A","上滑","UP")
    }
    check("重复路线" in cycle.navigation("A"))
    cycle.record("A","x","loading","打开条目","CLICK","可查看第二项")
    val np=navigationPrompt("比较条目","找第二项","两项均已读","阅读","第一项已完成","当前详情",cycle.navigation("delayed"),true)
    check("可查看第二项" in np && "第一项已完成" in np && "BACK" in np && "CLICK" !in np)
    println("PASS independent page choice, bypass local controls, oscillation and delayed rendering")
    check(!validDirection(PageState.PAGE_DONE,Destination.LOCAL,true,false))
    check(!validDirection(PageState.NO_PATH,Destination.LOCAL,true,false))
    check(validDirection(PageState.STUCK,Destination.BACK,true,true))
    check(!validDirection(PageState.STUCK,Destination.BACK,false,true))
    check(validDirection(PageState.CAN_ADVANCE,Destination.LOCAL,true,true))
    check(validDirection(PageState.CAN_ADVANCE,Destination.LOCAL,true,false))
    check(validDirection(PageState.TASK_DONE,Destination.DONE,true,true))
    check(validDirection(PageState.STUCK,Destination.PAUSE,false,true))
    val flat=Exploration(LoopMemory())
    flat.record("P","one","P","下滑","DOWN")
    check(!flat.stalled("P",0))
    flat.record("P","two","P","上滑","UP")
    check(flat.stalled("P",0) && !flat.stalled("Q",0))
    val productive=Exploration(LoopMemory())
    productive.record("P","one","P","第一项","CLICK")
    productive.record("P","two","P","第二项","CLICK")
    check(!productive.stalled("P",0) && productive.stalled("P",2))
    println("PASS page completion, stalled navigation, productive clicks and back safety")
    val chosen=ControlState(selected=true)
    val marked=ControlState(checked=true)
    val disabled=ControlState(enabled=false)
    val visualOnly=ControlState(visual="selected")
    val conflicting=ControlState(checked=false,visual="selected")
    check(listOf(chosen,marked,disabled,visualOnly,conflicting).all{it.readOnly})
    check(!disabled.active && !ControlState().readOnly && !ControlState(checked=false).readOnly)
    check("来源不一致" in conflicting.evidence)
    val evidence=stateSummary(List(90){"摘要$it" to ControlState(detail="普通内容")}+
        listOf("标签甲" to chosen,"开关乙" to marked,"选项丙" to visualOnly))
    check("标签甲【系统已选中】" in evidence && "开关乙【系统已勾选】" in evidence && "选项丙【视觉 selected】" in evidence)
    val already=LoopMemory()
    var checkpoint:Progress?=null
    already.save={checkpoint=it}
    already.rejectState("对象甲 已选中，本次未点")
    check(already.dispatched==0 && already.pending==null && checkpoint!!.completed==0)
    val continued=LoopMemory().apply{restore(checkNotNull(checkpoint))}
    repeat(60){continued.log("noise")}
    check("对象甲 已选中" in continued.stateHistory())
    check(validDirection(PageState.UNCERTAIN,Destination.VISION,true,false))
    check(!validDirection(PageState.STUCK,Destination.VISION,true,true))
    continued.finish(Evidence("已核验"))
    check(continued.stateHistory().isBlank())
    println("PASS native and visual state, conflicting evidence, non-dispatch feedback and restore")
    val regular=ControlState()
    check(regular.onSurface("overlay",false).readOnly && !regular.onSurface("overlay",true).readOnly)
    check(regular.onSurface("loading",true).readOnly && !regular.onSurface("page",false).readOnly)
    check(marked.onSurface("overlay",true).readOnly)
    val firstLabel=controlLabel("报告甲","标记","实心")
    val secondLabel=controlLabel("报告乙","标记","空心")
    val listFacts=stateSummary(listOf(firstLabel to marked,secondLabel to ControlState(checked=false)))
    check(listFacts.contains("报告甲 · 标记 · 实心【系统已勾选】") && listFacts.contains("报告乙 · 标记 · 空心【系统未勾选】"))
    check(observedStates(listOf("开关" to marked))!=observedStates(listOf("开关" to ControlState(checked=false))))
    println("PASS overlay and loading gates, same-label subjects, changed state during review")
    fun timed(t:String,objectName:String="甲")=sceneIdentity(listOf(t,"标题",objectName,"列表"))
    val dynamic=Exploration(LoopMemory())
    repeat(3){dynamic.record("node$it","DOWN","render$it","滑动","DOWN",scene=timed("01:0$it"))}
    check(dynamic.stalled("render4",0,timed("01:04")))
    check(!dynamic.stalled("render4",0,timed("01:04","乙")))
    check(sceneIdentity(listOf("01:01","01:02")).isEmpty())
    val budget=LoopMemory()
    repeat(32){budget.charge()}
    check(runCatching{budget.charge{false}}.isFailure && budget.calls==32)
    budget.charge{true}
    check(budget.calls==33)
    val cold=LoopMemory().apply{restore(budget.snapshot())}
    check(runCatching{cold.charge{false}}.isFailure && cold.calls==33)
    println("PASS animated timer, changed item, limited and consent-based model budget")
    val verified=ControlState(checked=true,visual="selected")
    check(verified.readOnly && verified.reversible(true,95))
    check(!verified.reversible(false,95) && !verified.reversible(true,60))
    check(!verified.onSurface("loading",true).reversible(true,95) && !conflicting.reversible(true,95))
    println("PASS generic routes, scoped handoff, privacy and explicit reversal gate")
    check(Review.decode("""{ "action": "OPEN" }""",setOf("OPEN"))=="OPEN")
    for(reply in listOf("""{"action":"OPEN","args":"x"}""","""{"action":"OPEN","action":"OPEN"}""","""{"action":"SEND"}""","""{"action":"STOP"}""")){
        check(runCatching{Review.decode(reply,setOf("OPEN"))}.isFailure)
    }
    val filtered=Stage("BILI",true,"安卓",2,"开发")
    val collection=CollectionRun(filtered)
    collection.accept(listOf("开发入门","其他","开发入门","开发进阶").map{Video(it,"author","05:00")})
    check(collection.count==2 && "其他" !in collection.report())
    check(PlanProtocol.parse("""{"actions":["A","B"]}""")==listOf("A","B"))
    for(bad in listOf("""{"actions":["A"],"args":1}""","""{"actions":["A"],"actions":["B"]}""","""{"actions":["A"]""","""{"actions":["A","B","C","D","E"]}""")){
        check(runCatching{PlanProtocol.parse(bad)}.isFailure)
    }
    // A port with no Android or search dependencies.
    class Fake:ToolPort {
        override val goal="验证两项"
        override val catalog=mapOf("A" to "第一项","B" to "第二项")
        var state=0
        var version=0
        var writes=0
        var lost=false
        override suspend fun observe():Observation {
            if(state==2)return Observation(version,"done",emptyList(),Evidence("verified","PRIVATE_RESULT"))
            val name=if(state==0)"A" else "B"
            return Observation(version,"state=$state",listOf(Tool(name,name,Kind.CLICK){
                writes++;state++;version++;true
            }))
        }
        override suspend fun verify(ticket:Ticket):String{
            check(!lost)
            check(ticket.revision==version-1)
            return "observed $state"
        }
    }
    val quiet=Steps{}
    val m=LoopMemory()
    val first=Fake()
    val snapshots=mutableListOf<Progress>()
    m.save={snapshots.add(it)}
    m.objective="phase one"
    ToolLoop(ToolPlanner{listOf("A","B")}).run(first,m,quiet,"first")
    check(m.calls==1 && m.completed==1 && first.writes==2)
    check(snapshots.first().uncertain=="A")
    check(runCatching{LoopMemory().restore(snapshots.first())}.isFailure)
    val restored=LoopMemory()
    restored.restore(snapshots.last())
    restored.resume("manual")
    val second=Fake()
    var round=0
    ToolLoop(ToolPlanner{ctx->
        check(ctx.recent.any{"DONE phase one" in it})
        check("PRIVATE_RESULT" !in ctx.toString())
        if(round++==0){second.version++;check(ctx.recent.any{"RESUME" in it})}
        else if(round==2)check(ctx.recent.any{"STALE" in it})
        if(second.state==1)check(ctx.recent.any{"observed 1" in it})
        ctx.available.toList()
    }).run(second,restored,quiet,"second")
    check(second.writes==2 && round==3)
    val lost=Fake().apply{lost=true}
    val restart=LoopMemory()
    val loop=ToolLoop(ToolPlanner{it.available.toList()})
    check(runCatching{loop.run(lost,restart,quiet,"unknown")}.isFailure)
    check(lost.writes==1 && restart.pending?.name=="A")
    lost.lost=false
    loop.run(lost,restart,quiet,"unknown")
    check(lost.writes==2 && restart.pending==null)
    val unauthorized=Fake()
    check(runCatching{ToolLoop(ToolPlanner{listOf("A","SEND")}).run(unauthorized,LoopMemory(),quiet,"bad")}.isFailure)
    check(unauthorized.writes==0)
    println("PASS tool loop, multi-call, state history, redaction, snapshot, stale plan, no replay, filtering")
    val page=listOf("100|A","320|B")
    check(!moved(page,listOf("99|A","315|B")))
    check(!moved(page,emptyList()))
    check(moved(page,listOf("100|B","320|C")))
    check(moved(page,listOf("100|C","320|D")))
    val receipt=Receipt("TEST",10,page)
    val saved=m.snapshot().copy(uncertain="B",proof=receipt)
    val recovering=LoopMemory()
    recovering.restore(saved)
    check(recovering.pending?.revision==receipt)
    check(runCatching{recovering.issue("B",42)}.isFailure)
    check(restored.recent().any{"A>B" in it})
    var guards=0
    var dispatched=false
    val conflict=Steps({if(++guards==2)throw YieldToUser("input")}){}
    check(runCatching{conflict.perform(Operation(Kind.CLICK,"SEARCH",{dispatch();dispatched=true},{}))}.isFailure)
    check(!dispatched)
    println("PASS resume, read-only recovery, discarded permit, pre-dispatch conflict")
    var permissions=0
    var actions=0
    var pageVersion=1
    val sensitive=object:ToolPort{
        override val goal="sensitive"
        override val catalog=mapOf("TYPE" to "fill")
        override suspend fun observe()=Observation(pageVersion,"state",listOf(
            Tool("TYPE","edit",Kind.WRITE,"authorize"){actions++;true}
        ),if(actions==1)Evidence("verified") else null)
        override suspend fun verify(ticket:Ticket)="verified"
        override suspend fun authorize(reason:String):Boolean{
            permissions++
            if(permissions==2)pageVersion++
            return permissions>1
        }
    }
    val task=LoopMemory()
    check(runCatching{loop.run(sensitive,task,quiet,"consent")}.exceptionOrNull() is YieldToUser)
    check(actions==0 && task.pending==null)
    task.resume("continued")
    loop.run(sensitive,task,quiet,"consent")
    check(permissions==3 && actions==1 && task.completed==1)
    actions=0
    var observations=0
    val rapid=object:ToolPort by sensitive{
        override fun autoAllowed(reason:String)=true
        override suspend fun authorize(reason:String):Boolean=error("unexpected approval")
        override suspend fun observe():Observation{observations++;return sensitive.observe()}
    }
    val rapidTask=LoopMemory()
    val rapidEvents=mutableListOf<Step>()
    loop.run(rapid,rapidTask,Steps{rapidEvents.add(it)},"auto")
    check(rapidTask.completed==1 && actions==1 && observations==3)
    check(rapidEvents.none{"权限" in it.label})
    println("PASS automatic action omits permission step and post-consent read; outcome still checked")
    println("PASS permission refused, resumed, stale authorization discarded, one dispatch")
    val events=mutableListOf<Step>()
    val steps=Steps{events.add(it)}
    var clicks=0
    val back=Operation(Kind.RESTORE,"返回",{dispatch()},{})
    val click=Operation(Kind.CLICK,"点击",{dispatch();++clicks},{check(it==1)},{back})
    steps.perform(click)
    check(steps.undo===back && events.last().phase==Phase.VERIFIED)
    check(runCatching{steps.perform(click)}.isFailure)
    check(steps.undo==null && clicks==2 && events.last().phase==Phase.UNKNOWN)
    val blocked=Steps({error("主屏冲突")}){events.add(it)}
    check(runCatching{blocked.perform(click)}.isFailure)
    check(clicks==2 && events.last().phase==Phase.FAILED)
    val late=launch(start=CoroutineStart.UNDISPATCHED){
        steps.perform(Operation(Kind.PLAN,"迟到响应",{
            withContext(NonCancellable){delay(20)}
        },{error("不应验收")}))
        steps.perform(click)
    }
    late.cancelAndJoin()
    check(events.last().phase==Phase.CANCELLED && clicks==2)
    println("PASS verified undo, unknown outcome, guard, cancellation")
}





private fun launcherChecks(){
    val clock=Target("com.google.android.deskclock","com.android.deskclock.DeskClock","时钟")
    val alias=Target("com.example","com.example.Shell\$Main","小")
    val alt=alias.copy(entry="com.example.Other",label="另一入口（测试）")
    val names=LauncherDirectory(listOf(clock,alias,alt,clock,clock.copy(pkg="dev.phoneuse.agent"),alt.copy(entry="bad;cmd")))
    check(names.entries.size==3 && names.entries.containsAll(listOf(clock,alias,alt)))
    check(names.catalog.values.toSet()==setOf(clock,alias,alt) && names.catalog.size==3)
    val oldCode=names.catalog.entries.single{it.value==clock}.key
    val changed=LauncherDirectory(listOf(clock))
    check(oldCode !in changed.catalog && changed.restore(clock.component)==clock)
    check(names.restore(clock.component)==clock && names.restore(alt.pkg)==null)
    check(LauncherDirectory(listOf(alt,clock)).restore(alias.component)==null)
    val notes=Target("dev.phoneuse.v2.pad","demo.Notes","本地便签")
    val available=LauncherDirectory(listOf(clock,notes,notes.copy(entry="demo.Pad")))
    check(available.entries.size==2 && available.restore("NOTES")==notes)
    for(value in listOf("notes",notes.component,notes.pkg," 本地便签 "))check(resolveEntry(available.catalog,value)=="NOTES")
    check(resolveEntry(names.catalog,alt.pkg)==null && resolveEntry(names.catalog,"")==null)
    check(resolveEntry(LauncherDirectory(listOf(clock,alt.copy(label=clock.label))).catalog,clock.label)==null)
    check(resolveEntry(names.catalog,"NOTES")==null)
    println("PASS launcher aliases, duplicate activities, stable restore, invalid component rejection")
    val privateTarget=Target(Target.MESSAGES,"Messages","信息")
    val publicTarget=Target(Target.BILI,"Public","视频")
    for(app in listOf(clock,alias,publicTarget)){
        check(routeFor(app,"TASK",false)==Route.PAGE && routeFor(app,"TASK",true)==Route.PAGE)
        check(routeFor(app,"LOOKUP",false)==Route.PAGE && routeFor(app,"OPEN",false)==Route.OPEN)
    }
    check(routeFor(privateTarget,"LOOKUP",true)==Route.LOCAL_SEARCH)
    check(routeFor(privateTarget,"TASK",true)==Route.PAGE && routeFor(privateTarget,"TASK",false)==Route.PAGE)
    check(runCatching{routeFor(privateTarget,"LOOKUP",false)}.isFailure)
    for(label in listOf("发送","删除")){
        check(!Approval.denied(privateTarget).containsMatchIn(label) && Approval.denied(clock).containsMatchIn(label))
        check(Approval.messageReview(privateTarget,"CLICK",false,label))
    }
    check(Approval.messageReview(privateTarget,"POINT",false,""))
    check(Approval.messageReview(privateTarget,"CLICK",true,"图标"))
    check(Approval.messageReview(privateTarget,"CLICK",false,"send_button"))
    check(!Approval.messageReview(privateTarget,"CLICK",false,"搜索"))
    check(!Approval.messageReview(clock,"CLICK",false,"发送"))
    check(Approval.credential("验证码") && Approval.credential("Verification code") && !Approval.credential("会议通知"))
    check(Approval.denied(privateTarget).containsMatchIn("支付"))
    println("PASS local lookup isolation, message UI routing, approval and private input guards")
    check(runCatching{routeFor(clock,"bad",true)}.isFailure)
    val initial=Stage(publicTarget.component,true,"甲",source="查找甲并整理")
    val handoff=checkNotNull(pageContinuation(initial,publicTarget,false,false))
    check(handoff.interactive && !handoff.search && handoff.query==initial.source)
    check(pageContinuation(initial,publicTarget,true,false)==null)
    check(pageContinuation(initial,publicTarget,false,true)==null)
    check(pageContinuation(initial.copy(app=privateTarget.component),privateTarget,false,false)==null)
    check(pageContinuation(initial,clock,false,false)==null)
}
