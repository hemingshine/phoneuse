package demo

import android.app.*
import android.content.Intent
import android.graphics.*
import android.hardware.display.*
import android.media.ImageReader
import android.os.*
import android.util.Log
import android.view.*
import android.widget.*
import kotlinx.coroutines.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

class Session:Instrumentation(){
    private val executor=Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val scope=CoroutineScope(SupervisorJob()+executor)
    private val closed=CountDownLatch(1)
    private val handler=Handler(Looper.getMainLooper())
    private lateinit var main:Console
    private lateinit var monitor:Monitor
    private lateinit var automation:UiAutomation
    private lateinit var model:DeepSeek
    private val asleep get()=java.io.File(targetContext.dataDir,"session.idle")
    private fun newReader():ImageReader{
            val output=ImageReader.newInstance(480,800,PixelFormat.RGBA_8888,3)
            output.setOnImageAvailableListener({src->
                if(reader!==src)return@setOnImageAvailableListener
                val im=src.acquireLatestImage()?:return@setOnImageAvailableListener
                draw(im)
            },handler)
            return output
    }
    private fun refreshSurface(){
        val vd=display?:return
        if(locked || activeGoal==null || !vd.display.isValid)return
        val previous=reader
        val fresh=newReader()
        try{vd.setSurface(fresh.surface)}catch(e:Exception){fresh.close();throw e}
        last=null
        reader=fresh
        previous?.setOnImageAvailableListener(null,null)
        previous?.close()
        Log.i("PUPerf","frame surface renewed")
    }
    private fun attachScreen(){
            val ui=automation
            val output=newReader()
            reader=output
            ui.adoptShellPermissionIdentity("android.permission.ADD_TRUSTED_DISPLAY")
            try{
                // Public, own content, presentation, trusted, independent focus, no focus stealing.
                // Avoid destroying third-party tasks on release.
                display=main.getSystemService(DisplayManager::class.java)
                    .createVirtualDisplay("PhoneUse V2",480,800,240,output.surface,82955)
            }finally{ui.dropShellPermissionIdentity()}
            val screen=checkNotNull(display).display
            check(screen.isValid && screen.displayId>0 && screen.flags and 6272==6272){"副屏隔离不可用"}
            check(android.provider.Settings.canDrawOverlays(targetContext)){"悬浮窗权限未就绪"}
            navigator=Navigator(ui,checkNotNull(display),model,{ask(it)},targetContext.packageManager,{last},{automatic},{ask("",it)},
                {msg,preview->ask("",msg,preview)},{msg,preview,option->ask("",msg,preview,option)}){ask("",it)}
        navigator.requestFrame={
            val epoch=generation
            handler.post{
                if(epoch==generation && !paused && last==null)
                    runCatching{refreshSurface()}.onFailure{Log.w("PhoneUse","无法刷新副屏输出")}
            }
        }
        asleep.delete()
    }
    private fun releaseScreen(){
        asleep.writeText(android.os.Process.myPid().toString())
        reader?.setOnImageAvailableListener(null,null)
        display?.release();display=null
        reader?.close();reader=null;last=null
    }
    private lateinit var navigator:Navigator
    @Volatile private var last:Bitmap?=null
    private var display:VirtualDisplay?=null
    private var reader:ImageReader?=null
    private var job:Job?=null
    private var cleanupJob:Job?=null
    private var watching:Job?=null
    private var transfer:CompletableDeferred<Boolean>?=null
    @Volatile private var automatic=false
    private suspend fun ask(name:String,warning:String?=null,preview:Bitmap?=null,option:PreviewOption?=null):Boolean{
        currentCoroutineContext().ensureActive()
        if(automatic){
            monitor.guard()
            navigator.guardTarget()
            currentCoroutineContext().ensureActive()
            return true
        }
        val answer=CompletableDeferred<Boolean>()
        return try{
            val token=generation
            val caller=currentCoroutineContext()
            handler.post{
                if(!caller.isActive || generation!=token)answer.cancel()
                else{
                    transfer=answer
                    if(automatic)answer.complete(true)
                    else if(!monitor.ask(name,true,warning,preview,option))answer.complete(false)
                }
            }
            answer.await()
        }finally{
            handler.post{if(transfer===answer){transfer=null;monitor.dismissQuestion()}}
        }
    }
    private var conflict:String?=null
    private fun takeover(pkg:String,epoch:Int){
        if(epoch!=generation || activeGoal==null || paused || conflict!=null || navigator.current!=pkg)return
        cancelRun()
        reason="同应用让行后继续"
        conflict=pkg
        val name=when(pkg){
            "tv.danmaku.bili"->"B站"
            "com.google.android.apps.messaging"->"信息"
            else->"目标应用"
        }
        status("主屏正在使用$name，请选择是否暂停")
        if(!monitor.ask(name))command("acceptPause")
        sync()
    }
    private fun watch(epoch:Int,waiting:String?=null){
        watching?.cancel()
        watching=scope.launch(Dispatchers.IO){
            while(isActive && generation==epoch){
                val pkg=waiting?:navigator.current
                if(pkg!=null){
                    val visible=runCatching{navigator.onMain(pkg)}.getOrNull()
                    if(waiting==null && visible==true){
                        handler.post{takeover(pkg,epoch)}
                    }else if(waiting!=null && visible==false){
                        delay(350)
                        if(runCatching{!navigator.onMain(pkg)}.getOrDefault(false)){
                            handler.post{
                                if(generation==epoch && conflict==pkg)activeGoal?.let{
                                    restoring=false;paused=true;begin(it)
                                }
                            }
                            return@launch
                        }
                    }
                }
                delay(250)
            }
        }
    }
    @Volatile private var generation=0
    private var memory=TaskMemory()
    private lateinit var store:TaskStore
    private var reason="用户恢复"
    private fun restore(saved:Triple<String,Progress,CollectionRun?>?){
        idle()
        val history=store.history()
        for(i in 0 until history.length()){
            val item=history.getJSONArray(i)
            val events=item.getJSONArray(1)
            main.turn(item.getString(0),List(events.length()){events.getString(it)},item.getString(2))
        }
        if(saved==null){status("等待指令");return}
        val (goal,p,local)=saved
        memory.stages=store.stages
        main.turn(goal,p.milestones+p.history.takeLast(12))
        if((p.uncertain!=null && p.proof==null)){
            conclude(goal,"上次提交缺少回执，无法确认结果，已阻止重发。")
            status("上次动作未确认，已禁止自动重发")
            return
        }
        memory.loop.restore(p)
        main.results(p.reports+listOfNotNull(memory.loop.partialReport()))
        if(local!=null)memory.collections[p.completed]=local

        activeGoal=goal;restoring=false;paused=true;reason="重启后用户确认继续"
        sync()
        status(p.apiHold?:if(p.uncertain!=null)"上次动作待确认，点继续只读核验" else "已恢复记录，完成 "+p.completed+" 段。点继续重新观察")
    }
    private var activeGoal:String?=null
    private var hidden=false
    private var paused=false
    private var restoring=false
    private var locked=false
    private var audit64:String?=null
    private var planProbe=false
    private var toolProbe=false
    private var probe=false
    private var trimChat=false
    override fun onCreate(args:Bundle?){super.onCreate(args);audit64=args?.getString("audit64");planProbe=args?.getString("planProbe")=="true";toolProbe=args?.getString("toolProbe")=="true";probe=args?.getString("probe")=="true";trimChat=args?.getString("trimChat")=="1";start()}
    private fun status(s:String){main.status.text=s;if(::monitor.isInitialized)monitor.progress.text=s;Log.i("PhoneUse",s.substringBefore("「"))}
    private fun render(){
        monitor.image.setImageBitmap(if(!hidden && !locked)last else null)
    }
    private fun draw(im:android.media.Image){
        im.use{
            if(locked || activeGoal==null)return
            val p=it.planes[0]
            val b=Bitmap.createBitmap(p.rowStride/4,it.height,Bitmap.Config.ARGB_8888)
            b.copyPixelsFromBuffer(p.buffer)
            last=Bitmap.createBitmap(b,0,0,it.width,it.height)
            render()
        }
    }
    private fun sync(){
        val running=activeGoal!=null
        main.live.text=when{conflict!=null->"等待让行";paused->"Ⅱ  已暂停";running->"●  执行中";display==null->"●  已就绪";else->"●  副屏在线"}
        val question=memory.loop.question?.takeIf{running && paused && !locked && conflict==null}
        main.composer.visibility=if(running && question==null)View.GONE else View.VISIBLE
        main.goal.hint=if(question==null)"输入任务…" else "补充信息发给 DeepSeek…"
        if(question!=null)main.results(memory.loop.reports+listOfNotNull(memory.loop.partialReport(),question))
        val version=generation
        main.choices(if(question!=null)memory.loop.choices else emptyList()){index->
            if(version==generation && paused && !locked && !moving && question!=null &&
                memory.loop.question==question && conflict==null)activeGoal?.let{begin(it,selection=index)}
        }
        main.controls.visibility=if(running)View.VISIBLE else View.GONE
        main.start.isEnabled=!running || question!=null
        main.goal.isEnabled=!running || question!=null
        main.pause.isEnabled=running&&!restoring
        main.pause.text=if(question!=null)"重新观察" else if(paused)"继续任务" else "暂停"
        main.stop.isEnabled=running
        listOf(main.start,main.pause,main.stop).forEach{it.alpha=if(it.isEnabled)1f else .45f}
        main.undo.visibility=if(paused && memory.loop.pending==null && memory.collections[memory.loop.completed]?.undo!=null)View.VISIBLE else View.GONE
        monitor.state(running,paused,hidden)
        if(!running)monitor.detach() else if(!locked){monitor.show();render()}
    }
    private fun bind(){
        monitor=Monitor(main.applicationContext,::command)
        main.control=::command
        main.auto.isEnabled=true
        main.background={_->
            if(!locked && !moving && activeGoal!=null)monitor.show()
            render()
        }
    }
    private var moving=false
    private fun moveAndStop(){
        val goal=activeGoal?:return
        if(locked || moving)return
        val pkg=navigator.current
        val writer=job
        cancelRun()
        val epoch=generation
        moving=true
        monitor.detach()
        main.auto.isEnabled=false
        main.pause.isEnabled=false;main.stop.isEnabled=false;main.start.isEnabled=false
        status("任务已停，正在核对副屏窗口")
        val test=audit64=="offlinePad" && pkg=="dev.phoneuse.v2.pad"
        if(!test)store.clear()
        job=scope.launch{
            writer?.join()
            val moved=try{
                pkg!=null && navigator.handoff(pkg){
                    check(epoch==generation && !main.getSystemService(KeyguardManager::class.java).isDeviceLocked)
                }
            }catch(e:CancellationException){throw e}
            catch(_:Exception){false}
            // Window enumeration can lag the task stack during Android's move animation.
            // Keep the display if there is any other resident or the result is uncertain.
            val empty=if(moved)navigator.awaitVacant() else runCatching{navigator.emptyDisplay()}.getOrDefault(false)
            handler.post{
                if(generation!=epoch)return@post
                moving=false;main.auto.isEnabled=true
                val msg=if(moved)"任务已停止，原应用窗口已移到主屏" else "任务已停止，未能确认原窗口移到主屏"
                if(!test)conclude(goal,msg+"。已发出的操作不会自动撤销。"+(memory.loop.reports+listOfNotNull(memory.loop.partialReport())).joinToString("\n"))
                if(empty)releaseScreen()
                idle();status(msg)
                if(test){
                    Log.i("PUAudit","handoff main=$moved empty=$empty idle="+(activeGoal==null)+" stopped="+(writer?.isCompleted==true))
                    audit64=null
                }
            }
        }
    }
    private fun command(cmd:String){
        if(cmd.startsWith("pause") || cmd.startsWith("stop") || cmd in setOf("autoOff","autoOn","lock","acceptPause","handoff"))
            Log.i("PhoneUse","control="+cmd+" active="+(activeGoal!=null)+" paused="+paused)
        if(moving && cmd!="exit"){
            if(cmd=="lock"){locked=true;last=null;monitor.detach()}
            return
        }
        when(cmd){
            "handoff"->moveAndStop()
            "autoOn"->{
                automatic=true
                if(!locked && conflict==null)transfer?.complete(true)
            }
            "autoOff"->{
                automatic=false
                if(activeGoal!=null && !paused && conflict==null){
                    cancelRun();restoring=false;paused=true;sync();status("已关闭免审批，继续时重新观察")
                }
            }
            "moveYes"->transfer?.complete(true)
            "moveNo"->transfer?.complete(false)
            "console"->main.getSystemService(ActivityManager::class.java).appTasks
                .firstOrNull{it.taskInfo.taskId==main.taskId}?.moveToFront()
            "exit"->{cancelRun();closed.countDown()}
            "run"->if(activeGoal==null)begin(main.goal.text.toString().trim())
                else if(paused && memory.loop.question!=null && main.goal.text.isNotBlank())begin(checkNotNull(activeGoal))
            "undo"->if(paused)activeGoal?.let{begin(it,true)}
            "hide"->{hidden=!hidden;sync();render()}
            "acceptPause"->if(conflict!=null){
                cancelRun();restoring=false;paused=true;sync();status("已暂停，恢复前将重新核验")
            }
            "waitAway"->conflict?.let{
                monitor.dismissQuestion();status("等待离开目标应用");watch(generation,it)
            }
            "pause","pauseOverlay"->if(!restoring)activeGoal?.let{
                if(paused)begin(it)
                else {reason="用户手动暂停后继续";cancelRun();restoring=false;paused=true;sync();status("已暂停，恢复时重新观察")}
            }
            "stop","stopOverlay","stopNotice","stopPrompt"->if(activeGoal!=null){
                val source=when(cmd){"stopOverlay"->"悬浮窗";"stopNotice"->"通知栏";"stopPrompt"->"审批窗口";else->"控制台"}
                val goal=checkNotNull(activeGoal)
                val writer=job
                val nav=if(::navigator.isInitialized)navigator else null
                val priorCleanup=cleanupJob
                cancelRun()
                conclude(goal,"已从${source}结束任务。已执行的操作不会自动撤销。"+
                    (memory.loop.reports+listOfNotNull(memory.loop.partialReport())).joinToString("\n"))
                idle();status("任务已停止")
                if(nav!=null){
                    cleanupJob=scope.launch{
                        priorCleanup?.join()
                        withTimeoutOrNull(2500){writer?.join()}
                        val empty=runCatching{nav.abandon()}.getOrDefault(false)
                        handler.post{
                            if(activeGoal==null && !moving && ::navigator.isInitialized && navigator===nav){
                                if(empty)releaseScreen()
                                sync()
                            }
                        }
                    }
                }
            }
            "lock"->{locked=true;cancelRun();last=null;monitor.detach();render()
                if(activeGoal!=null){restoring=false;paused=true;sync();status("已锁屏，解锁后可继续")}}
        }
    }
    private fun cancelRun(){
        if(activeGoal!=null)main.interruptStep()
        generation++;job?.cancel();watching?.cancel()
        conflict=null;transfer?.cancel();transfer=null
        if(::monitor.isInitialized)monitor.dismissQuestion()
    }
    private fun conclude(goal:String,text:String){
        val events=main.complete(text)
        runCatching{store.append(goal,events,text)}.onFailure{Log.w("PhoneUse","history write failed")}
        store.clear()
    }
    private fun idle(){
        last=null
        watching?.cancel()
        if(::navigator.isInitialized)navigator.clearTarget()
        if(memory.loop.question!=null)main.goal.setText("")
        memory=TaskMemory()
        activeGoal=null;paused=false;restoring=false;sync()
    }
    private fun begin(goal:String,reverse:Boolean=false,selection:Int?=null){
        val reply=if(selection==null && paused && memory.loop.question!=null && !reverse)main.goal.text.toString().trim() else null
        if(reply!=null && reply.length>160){status("补充信息请限制在 160 字以内");return}
        if(goal.length>400){status("请将任务限制在 400 字以内");return}
        if(goal.isEmpty()){status("请输入任务");return}
        if(display==null){
            try{attachScreen()}catch(e:Exception){
                releaseScreen();status("重新连接副屏失败，请重新启动调试会话");return
            }
        }
        cancelRun()
        if(reply!=null || selection!=null){
            main.goal.setText("")
            main.step(Step(Kind.CHECK,"已回复 · "+(selection?.let{memory.loop.choices[it]}?:reply.orEmpty().ifBlank{"重新观察"}),Phase.OBSERVED))
            main.results(memory.loop.reports)
        }
        val pendingCleanup=cleanupJob
        val previous=job
        val resuming=paused
        if(!resuming){memory=TaskMemory();hidden=false;store.stages=emptyList()}
        val checkpoint=memory
        val epoch=generation
        val resumeReason=reason
        checkpoint.loop.save={p->if(epoch==generation)store.stages=checkpoint.stages;store.write(goal,p,checkpoint.collections[p.completed]){epoch==generation}}
        restoring=reverse;locked=false
        activeGoal=goal;paused=false;if(!resuming)main.turn(goal);sync()
        // Idle drops pixels. A static activity need not produce a new buffer on its own.
        if(last==null)runCatching{refreshSurface()}.onFailure{Log.w("PhoneUse","等待副屏重新出帧")}
        status(if(resuming)"正在重新核验任务" else "正在检查执行环境")
        monitor.notifyStop()
        job=scope.launch{
            pendingCleanup?.join()
            previous?.join()
            navigator.clearTarget()
            if(!resuming)navigator.newTask()
            else checkpoint.loop.resume(resumeReason)
            handler.post{if(epoch==generation && activeGoal!=null)watch(epoch)}
            val steps=Steps({
                monitor.guard()
                navigator.guardTarget()
                if(generation!=epoch)throw CancellationException("会话已失效")
            }){event->
                handler.post{
                    if(generation==epoch){
                        main.step(event)
                        if(event.phase==Phase.RUNNING)status(event.label)
                        Log.i("PhoneUse","node "+event.kind+" "+event.phase+" "+event.ms+"ms")
                    }
                }
            }
            fun finishRun(msg:String,ok:Boolean=false,release:Boolean=false){handler.post{
                if(generation==epoch){
                    if(!ok && (checkpoint.stages.isNotEmpty() || msg.contains("模型 HTTP") || msg.contains("超时"))){
                        main.interruptStep();watching?.cancel();restoring=false;paused=true;reason="中断后重新核验"
                        sync();status(msg+" · 可继续");return@post
                    }
                    val answer=(listOf(msg)+checkpoint.loop.reports).joinToString("\n\n")
                    if(release)releaseScreen()
                    conclude(goal,answer)
                    idle();status(if(ok)"等待指令" else "任务未完成")
                }
            }}
            try{
                val result=withTimeout(300000){
                    monitor.awaitNotice()
                    if(selection!=null){
                        val stage=checkpoint.stages.getOrNull(checkpoint.loop.completed)
                        checkpoint.loop.select(selection,stage?.objective?.ifBlank{stage.query}.orEmpty())
                    }else if(reply!=null)checkpoint.loop.answer(reply)
                    if(!reverse)checkpoint.loop.confirmApiResume(navigator.authorize)
                    if(reverse)navigator.rollback(goal,checkpoint,steps)
                    val summary=navigator.chain(goal,steps,checkpoint)
                    summary+navigator.cleanup(steps)
                }
                finishRun(result,true,navigator.emptyDisplay())
            }catch(e:ModelHttpError){
                if(epoch!=generation)return@launch
                Log.w("PhoneUse",e.message.orEmpty())
                runCatching{checkpoint.loop.pauseForApi(e)}.onFailure{Log.w("PhoneUse","failed to save API pause")}
                handler.post{
                    if(epoch==generation){
                        watching?.cancel();restoring=false;paused=true
                        reason=e.message.orEmpty()
                        main.step(Step(Kind.CHECK,"模型请求已停止 · "+reason,Phase.SKIPPED))
                        sync();status("已暂停 · "+reason)
                    }
                }
            }catch(e:NeedDetails){
                val empty=runCatching{navigator.emptyDisplay()}.getOrDefault(false)
                handler.post{
                    if(epoch==generation){
                        if(empty)releaseScreen()
                        conclude(goal,e.message?:"请补充任务目标")
                        idle()
                        main.goal.setText(goal)
                        main.goal.setSelection(goal.length)
                        status(if(e.boundary)"此操作需要手动处理" else "请补充上面的指令后重新发送")
                    }
                }
            }catch(e:SameApp){
                handler.post{takeover(e.pkg,epoch)}
            }catch(e:YieldToUser){
                handler.post{
                    if(generation==epoch){
                        reason=e.message?:"中断后恢复"
                        val unfinished=checkpoint.collections[checkpoint.loop.completed]?.takeIf{it.count>0}
                        main.results(checkpoint.loop.reports+listOfNotNull(unfinished?.report(),checkpoint.loop.partialReport()))
                        main.step(Step(Kind.CHECK,"暂停原因 · "+e.message,Phase.OBSERVED))
                        watching?.cancel();restoring=false;paused=true;sync();status("已暂停 · "+e.message)
                    }
                }
            }catch(e:TimeoutCancellationException){
                finishRun("超时，未确认的动作不会重发")
            }catch(e:CancellationException){throw e}
            catch(e:org.json.JSONException){
                Log.w("PhoneUse","invalid model response; payload omitted")
                finishRun("模型回复格式不完整，需重新核对现场",false,runCatching{navigator.emptyDisplay()}.getOrDefault(false))
            }
            catch(e:Exception){
                Log.w("PhoneUse","interrupted",e)
                finishRun("执行中断 · "+(e.message?:"请核对副屏").take(70),false,runCatching{navigator.emptyDisplay()}.getOrDefault(false))
            }
            catch(e:LinkageError){
                Log.e("PhoneUse","linkage error",e)
                finishRun("运行组件校验失败，请重新安装最新版本",false,runCatching{navigator.emptyDisplay()}.getOrDefault(false))
            }
        }
    }
    override fun onStart(){
        try{
            val ui=getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
            ui.serviceInfo=ui.serviceInfo.apply{
                flags=flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or android.accessibilityservice.AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
            }
            main=startActivitySync(Intent(targetContext,Console::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as Console
            runOnMainSync{bind()}
            automation=ui
            val key=ModelVault.load(targetContext)
            check(key.isNotBlank()){"模型凭据未就绪"}
            model=DeepSeek(key)
            attachScreen()
            store=TaskStore(targetContext)
            if(trimChat){store.keepLatest(1);trimChat=false}
            audit64?.let{data->scope.launch{ToolProbe.audit(model,targetContext.packageManager,if(data=="offlinePad")"offline" else data)}}
            if(planProbe)scope.launch{ToolProbe.planning(model,targetContext.packageManager)}
            if(toolProbe){
                runOnMainSync{ToolProbe.text(main)}
                scope.launch{ToolProbe.vision(model)}
            }
            if(probe)scope.launch{VisionProbe.run(model)}
            val saved=store.read()
            val padTest=audit64=="offlinePad" && saved==null
            if(!padTest && audit64=="offlinePad")audit64=null
            val empty=saved==null && navigator.emptyDisplay()
            runOnMainSync{if(empty && !padTest)releaseScreen();restore(saved)}
            if(padTest)scope.launch{
                try{
                    navigator.setupOfflinePad()
                    runOnMainSync{
                        check(activeGoal==null && !main.auto.isChecked)
                        main.auto.isChecked=true
                        activeGoal="离线验证移屏"
                        job=scope.launch{awaitCancellation()}
                        sync();monitor.notifyStop()
                    }
                    monitor.awaitNotice()
                    withTimeout(2000){
                        check(ask("","目录中有钱包"))
                        check(ask("","操作普通按钮"))
                        check(ask("","核对金额") && transfer==null)
                    }
                    runOnMainSync{
                        main.auto.isChecked=false
                        check(!automatic && paused && monitor.shown)
                        Log.i("PUAudit","PASS automation, automatic approval, revoke and pause")
                        monitor.offlineHandoff()
                    }
                }catch(e:Exception){
                    runOnMainSync{main.auto.isChecked=false}
                    Log.e("PUAudit","offline pad test failed",e)
                }
            }
            val ready=java.io.File(targetContext.dataDir,"session.ready")
            ready.writeText(android.os.Process.myPid().toString())
            try{closed.await()}finally{ready.delete()}
        }catch(t:Throwable){Log.e("PhoneUse","session failed",t)}
        finally{
            runOnMainSync{
                cancelRun();scope.cancel()
                if(::main.isInitialized)main.background={}
                if(::monitor.isInitialized)monitor.close()
                reader?.setOnImageAvailableListener(null,null)
                display?.release();reader?.close();last=null
            }
            executor.close();finish(0,Bundle())
        }
    }
}






