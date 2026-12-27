package demo

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay

// No Android imports. Only ContextView crosses the planner boundary.
data class ContextView(val goal:String,val catalog:Map<String,String>,val available:Set<String>,
                       val facts:String,val recent:List<String>)
fun interface ToolPlanner { suspend fun plan(context:ContextView):List<String> }

data class Tool(val name:String,val label:String,val kind:Kind,val warning:String?=null,val invoke:()->Boolean)
data class Evidence(val summary:String,val localResult:String?=null,val partial:Boolean=false)
data class Observation(val revision:Any,val facts:String,val tools:List<Tool>,val done:Evidence?=null)
// Only local evidence for checking an interrupted submission. Never a reusable capability.
data class Receipt(val scope:String,val task:Int,val before:List<String>)
interface Recoverable { fun receipt():Receipt? }
data class Ticket(val serial:Int,val name:String,val revision:Any)

class AdapterUnavailable(message:String):IllegalStateException(message)

interface ToolPort {
    suspend fun authorize(reason:String):Boolean=false
    fun autoAllowed(reason:String):Boolean=false
    val goal:String
    val catalog:Map<String,String>
    suspend fun observe():Observation
    // Read-only with respect to the outside world. Must validate the expected effect.
    suspend fun verify(ticket:Ticket):String
}

data class Progress(val calls:Int,val rounds:Int,val dispatched:Int,val completed:Int,val partial:Boolean,
    val history:List<String>,val milestones:List<String>,val reports:List<String>,val uncertain:String?,val proof:Receipt?=null,val trail:List<Hop> = emptyList(),val issued:List<String> = emptyList(),val observations:List<String> = emptyList(),val apiHold:String?=null,val notes:List<RouteNote> = emptyList(),val question:String?=null,val choices:List<String> = emptyList(),val outcomeQuestion:Boolean=false,val board:BoardState=BoardState(),val alarmAnswer:String="")
class LoopMemory {
    val board=ProgressBoard()
    var alarmAnswer=""
        private set
    // Milestones contain only the short model-visible summary. Local-only search
    // reports, drafts, approvals and handles must never enter a later prompt.
    fun progressContext()=buildString{
        if(milestones.isNotEmpty()){
            appendLine("此前阶段记录（仅作背景，不能充当本阶段的证据或授权，不要重做）")
            milestones.takeLast(6).forEach{appendLine(it.take(260))}
        }
        append(board.summary())
    }
    fun partialReport()=listOf(board.report(),board.unresolvedReport()).filter{it.isNotBlank()}
        .joinToString("\n").takeIf{it.isNotBlank()}?.let{"本阶段进度（未整体验收）\n"+it}
    var save:(Progress)->Unit={}
    fun snapshot()=Progress(calls,rounds,dispatched,completed,partial,history.toList(),milestones.toList(),reports.toList(),pending?.name,
        (pending?.revision as? Recoverable)?.receipt() ?: pending?.revision as? Receipt,trail.toList(),issued.toList(),observations.toList(),apiHold,notes.values.toList(),question,choices,outcomeQuestion,board.state,alarmAnswer)
    fun restore(p:Progress){
        check((p.uncertain==null || p.proof!=null) && p.completed==p.milestones.size && completed==0 && pending==null)
        board.restore(p.board);alarmAnswer=p.alarmAnswer
        apiHold=p.apiHold
        question=p.question
        outcomeQuestion=p.outcomeQuestion && question!=null && p.uncertain==null
        choices=if(outcomeQuestion)outcomeChoices else if(question!=null)cleanChoices(p.choices) else emptyList()
        calls=p.calls;rounds=p.rounds;dispatched=p.dispatched;completed=p.completed;partial=p.partial
        if(p.uncertain!=null)pending=Ticket(p.dispatched,p.uncertain,checkNotNull(p.proof))
        trail.addAll(p.trail.takeLast(48))
        p.notes.filter{it.step in 0..trail.size}.forEach{notes[it.step]=it}
        issued.addAll(p.issued.takeLast(48))
        observations.addAll(p.observations.takeLast(24))
        history.addAll(p.history.takeLast(48));milestones.addAll(p.milestones);reports.addAll(p.reports)
        log("RESTART 旧窗口与动作许可均失效")
    }
    private val history=ArrayDeque<String>()
    var calls=0;private set
    var rounds=0;private set
    var dispatched=0;private set
    var pending:Ticket?=null;private set
    var completed=0;private set
    var objective=""
    var remaining=""
    private val milestones=mutableListOf<String>()
    val reports=mutableListOf<String>()
    var partial=false;private set
    private val observations=mutableListOf<String>()
    fun rememberState(note:String){
        val item=note.take(380)
        observations.remove(item)
        if(observations.size>=24)observations.removeAt(0)
        observations.add(item)
    }
    fun stateHistory()=observations.joinToString("\n")
    // Keep corrections and independent checks visible even after long runs.
    // Detailed observations remain available to strategy and final verification.
    fun decisionHistory():String{
        val important=observations.filter{it.startsWith("用户澄清") || it.startsWith("独立复核") ||
            it.startsWith("未执行")}.takeLast(6)
        val include=(important+observations.takeLast(3)).toSet()
        return observations.filter{it in include}.joinToString("\n")
    }
    fun rejectState(note:String){
        check(pending==null)
        rememberState("未执行，禁止重试相同状态的目标："+note)
        log("REJECT "+note)
        save(snapshot())
    }
    private val issued=mutableSetOf<String>()
    fun wasSent(action:String)=action in issued || history.any{it.startsWith("$completed SENT ") && it.endsWith(" "+action)}
    fun reviews()=history.filter{it.startsWith("$completed REVIEW ")}.takeLast(8)
    internal val trail=mutableListOf<Hop>()
    // A note describes the observation BEFORE an action. Revision replaces the draft.
    // Only an actual Hop at the same index can supply an execution result.
    internal val notes=linkedMapOf<Int,RouteNote>()
    var question:String?=null
        private set
    var choices:List<String> = emptyList()
        private set
    var outcomeQuestion=false
        private set
    private val outcomeChoices=listOf("我已确认，本阶段已完成","尚未完成，继续查找")
    private fun cleanChoices(values:List<String>)=values.map{it.trim()}.filter{
        it.length in 1..38 && it.none(Char::isISOControl)
    }.distinct().take(3).takeIf{it.size>=2}.orEmpty()
    fun askUser(prompt:String,options:List<String> = emptyList()):Nothing{
        check(pending==null && prompt.isNotBlank())
        question=prompt.take(160)
        choices=cleanChoices(options)
        outcomeQuestion=false
        save(snapshot())
        throw YieldToUser("需要补充信息，请在对话中确认")
    }
    fun askOutcome(goal:String,reason:String):Nothing{
        check(pending==null && goal.isNotBlank())
        question="本阶段目标 · "+goal.take(90)+"\n"+reason.take(140)+"\n这个目标已经达成了吗？"
        choices=outcomeChoices
        outcomeQuestion=true
        save(snapshot())
        throw YieldToUser("请确认当前阶段的结果")
    }
    fun select(index:Int,stage:String){
        val label=choices[index]
        check(pending==null && question!=null)
        if(outcomeQuestion && index==0){
            check(stage.isNotBlank())
            objective=stage
            finish(Evidence("用户确认完成","用户确认本阶段已完成 · "+stage))
        }else answer(label)
    }
    private fun clearQuestion(){question=null;choices=emptyList();outcomeQuestion=false}
    fun answer(text:String){
        val prompt=checkNotNull(question)
        require(text.length<=160 && pending==null)
        if(prompt==ALARM_QUESTION){
            val picked=choices.singleOrNull{it==text.trim()}?:
                AlarmTime.choices("设置闹钟"+text.trim()).singleOrNull()?.takeIf{it in choices}
            if(picked==null)throw YieldToUser("请选择其中一个时间或输入对应的 24 小时时间")
            alarmAnswer=picked
        }
        if(outcomeQuestion && text==outcomeChoices[1]){
            board.pending("")
            board.recover(Repair.UNPROVEN,"用户要求继续查找，重新观察，切勿重放先前写入")
        }
        rememberState("用户澄清（仅说明原目标，不增加权限） · ${prompt.take(155)} · "+text.ifBlank{"用户选择重新观察现场"})
        clearQuestion()
        save(snapshot())
    }
    fun rememberRoute(note:RouteNote){
        require(note.step==trail.size)
        notes[note.step]=note
        save(snapshot())
    }
    fun recent():List<String>{
        val events=history.filter{it.startsWith("$completed ")}
        val prior=events.dropLast(10).filter{" OK " in it}.map{it.split(" ")[3]}
        val summary=if(prior.isEmpty())emptyList() else listOf("本段早期已执行（不代表目标达成） "+prior.joinToString(">"))
        return milestones.takeLast(6)+summary+reviews().filterNot{it in events.takeLast(10)}+events.takeLast(10)
    }
    fun resume(reason:String){log("RESUME "+reason+" · discard prior plan, observe again")}
    fun log(event:String){
        if(history.size>=48){
            val discard=history.firstOrNull{!it.startsWith("$completed REVIEW ")}
            if(discard!=null)history.remove(discard) else history.removeFirst()
        }
        history.addLast("$completed "+event.take(120))
    }
    fun round(){check(++rounds<=96){"任务观察次数达到上限"}}
    var apiHold:String?=null
        private set
    internal fun pauseForApi(error:ModelHttpError){
        apiHold=error.message.takeIf{error.needsConfirmation}
        log("API 暂停 "+error.message)
        save(snapshot())
    }
    suspend fun confirmApiResume(ask:suspend (String)->Boolean){
        val detail=apiHold?:return
        if(!ask("$detail。重复相同请求可能再次失败。确认问题已处理并允许重新观察、重新请求模型吗？"))
            throw YieldToUser("未重新请求 · $detail")
        apiHold=null
        save(snapshot())
    }
    private var callLimit=32
    // Preserve room for both the mandatory verdict and its consistency audit.
    internal val canPrefetch get()=callLimit-calls>=3
    suspend fun charge(extend:suspend (String)->Boolean={false}){
        if(calls>=callLimit){
            if(!extend("本任务执行阶段已请求 $calls 次模型调用。是否允许本次继续最多 16 次？可能增加 API 费用。"))
                throw YieldToUser("未增加模型预算，未发送新请求")
            callLimit=calls+16
        }
        calls++
    }
    fun issue(name:String,revision:Any):Ticket{
        check(pending==null && dispatched<48){"有操作待核验或已达到执行上限"}
        issued.add(name)
        return Ticket(++dispatched,name,revision).also{pending=it;log("SENT #${it.serial} $name");save(snapshot())}
    }
    fun confirm(ticket:Ticket,summary:String){
        check(pending==ticket)
        log("OK #${ticket.serial} ${ticket.name} $summary")
        pending=null
        save(snapshot())
    }
    fun finishUnverified(reason:String){
        finish(Evidence("部分结果待核实",reason+"\n"+board.unresolvedReport(),partial=true))
    }
    fun finish(e:Evidence){
        check(e.partial || board.state.unverified.isEmpty()){"还有未核实的操作"}
        check(pending==null)
        val path=history.filter{it.startsWith("$completed OK ")}.map{it.split(" ")[3]}
        val confirmed=board.state.results.filter{it.boundary.isBlank()}.takeLast(4)
            .joinToString(" / "){"G"+(it.index+1)+" "+it.subject.take(32)}
        milestones.add((if(e.partial)"PARTIAL " else "DONE ")+objective+" "+path.takeLast(5).joinToString(">").take(72)+
            " "+e.summary.take(80)+" "+confirmed)
        log("DONE "+e.summary)
        reports.add(listOfNotNull(e.localResult?:"$objective · "+e.summary,board.report().takeIf{it.isNotBlank()}).joinToString("\n"))
        board.clear();alarmAnswer=""
        partial=partial||e.partial
        clearQuestion()
        trail.clear();notes.clear();issued.clear();observations.clear()
        completed++
        save(snapshot())
    }
}

object PlanProtocol {
    private val packet=Regex("""\s*\{\s*"actions"\s*:\s*\[\s*"[A-Z_]+"(?:\s*,\s*"[A-Z_]+"){0,3}\s*\]\s*\}\s*""")
    fun parse(raw:String):List<String>{
        check(raw.length<=512 && packet.matches(raw)){"拒绝不完整或包含额外字段的计划"}
        return Regex("[A-Z_]+").findAll(raw).map{it.value}.toList()
    }
}

class ToolLoop(private val planner:ToolPlanner,private val now:()->Long={System.nanoTime()/1000000}){
    suspend fun run(port:ToolPort,m:LoopMemory,steps:Steps,prefix:String){
        // A suffix is a prediction, never an authorization. It is not checkpointed.
        val future=ArrayDeque<String>()
        var stalled=0
        var previous:Any?=null
        var invalid=0
        var empty=0
        var expected:Any?=null
        suspend fun reconcile(ticket:Ticket){
            check(ticket.name in port.catalog){"恢复工具不在授权范围"}
            val result=port.verify(ticket)
            currentCoroutineContext().ensureActive()
            m.confirm(ticket,result)
        }
        m.pending?.let{ticket->
            steps.perform(Operation(Kind.CHECK,"$prefix · 只读恢复",submit={reconcile(ticket)},verify={}))
        }
        while(true){
            currentCoroutineContext().ensureActive()
            m.round()
            val view=port.observe()
            if(view.done!=null){
                steps.perform(Operation(Kind.CHECK,"$prefix · "+view.done.summary,submit={view.done},verify={m.finish(it)}))
                return
            }
            if(view.tools.isEmpty()){
                future.clear()
                if(++empty>24)throw AdapterUnavailable("当前页缺少专用控件")
                delay(250);continue
            }
            empty=0
            if(view.revision==previous)stalled++ else stalled=0
            previous=view.revision
            if(stalled>=4)throw AdapterUnavailable("专用操作未产生新证据")
            val allowed=view.tools.map{it.name}.toSet()
            check(allowed.size==view.tools.size && allowed.all{it in port.catalog})
            if(expected!=view.revision || future.firstOrNull() !in allowed)future.clear()
            val observed=now()
            if(future.isEmpty()){
                val context=ContextView("$prefix "+port.goal+"；后续目标概览 "+m.remaining,port.catalog,allowed,view.facts,m.recent())
                m.charge(port::authorize)
                val plan=steps.perform(Operation(Kind.PLAN,"$prefix · 根据现场规划",submit={planner.plan(context)},
                    verify={actions->
                        if(actions==listOf("STOP")){
                            m.log("STOP model declined")
                            throw YieldToUser("模型未选择动作，可核对后恢复")
                        }
                        check(actions.size in 1..4 && actions.all{it in port.catalog}){"计划包含未授权工具"}
                    }))
                if(plan.first() !in allowed){
                    if(++invalid>2)throw AdapterUnavailable("专用工具与当前页不匹配")
                    m.log("REJECT ${plan.first()} unavailable");continue
                }
                future.addAll(plan)
            }
            val action=future.removeFirst()
            val fresh=port.observe()
            if(now()-observed>15000 || fresh.revision!=view.revision || fresh.done!=null){
                future.clear();m.log("STALE $action");continue
            }
            var tool=fresh.tools.singleOrNull{it.name==action && it.name in port.catalog}
            if(tool==null){future.clear();m.log("REVOKED $action");continue}
            val warning=tool.warning
            if(warning!=null && !port.autoAllowed(warning)){
                steps.perform(Operation(Kind.CHECK,"$prefix · 核对单次权限",submit={
                    if(!port.authorize(warning))throw YieldToUser("未获授权，继续时将重新询问")
                },verify={}))
                val reviewed=port.observe()
                val candidate=reviewed.tools.singleOrNull{it.name==action && it.warning==warning}
                if(reviewed.revision!=fresh.revision || reviewed.done!=null || candidate==null){
                    future.clear();m.log("STALE approval $action");continue
                }
                tool=candidate
            }
            // The only writer is a fresh local capability, never code or parameters from the model.
            steps.perform(Operation(tool.kind,"$prefix · "+tool.label,submit={
                dispatch()
                val ticket=m.issue(action,fresh.revision)
                currentCoroutineContext().ensureActive()
                check(tool.invoke()){"投递结果未知，不重复操作"}
                ticket
            },verify={reconcile(it)}))
            invalid=0
            expected=if(future.isEmpty())null else port.observe().revision
        }
    }
}
