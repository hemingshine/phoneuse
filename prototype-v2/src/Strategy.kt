package demo

import kotlinx.coroutines.ensureActive

// No device handles and no action return type. Recall can only read this stage's observations.
internal sealed interface Deliberation {
    data class Recall(val ids:List<Int>):Deliberation
    data class Revise(val note:RouteNote):Deliberation
    data class Ask(val question:String,val options:List<String> = emptyList()):Deliberation
}

internal class Strategy(private val memory:LoopMemory){
    val active get()=memory.notes.values.lastOrNull()
    private fun abbreviated(h:Hop)=h.after.length>52 || h.before.length>42 || h.delta.length>52
    fun candidates()=memory.trail.dropLast(2).mapIndexedNotNull{i,h->if(abbreviated(h))i+1 else null}
    fun index()=memory.trail.mapIndexed{i,h->
        "#${i+1} ${h.place.ifBlank{h.before}.take(42)} · ${h.action.take(36)} → ${h.after.ifBlank{h.delta}.take(52)}"+
            if(abbreviated(h))" [可展开]" else ""
    }.joinToString("\n")
    fun latest()=memory.trail.indices.toList().takeLast(2).joinToString("\n"){recall(it+1)}
    private fun recall(i:Int):String{
        val h=memory.trail[i-1]
        return "#$i 操作前 ${h.before}；执行 ${h.action}；预期（猜测）${h.expected}；回读 ${h.after}；变化 ${h.delta}"
    }
    suspend fun decide(initial:List<Int> = emptyList(),request:suspend (String)->Deliberation):RouteNote{
        require(initial.size<=5 && initial.all{it in 1..memory.trail.size})
        val selected=initial.toCollection(linkedSetOf())
        repeat(if(initial.isEmpty())3 else 2){
            when(val result=request(selected.joinToString("\n",transform=::recall))){
                is Deliberation.Ask->memory.askUser(result.question,result.options)
                is Deliberation.Recall->{
                    val ids=result.ids
                    if(ids.isEmpty() || ids.size>5 || ids.any{it !in 1..memory.trail.size} || !selected.addAll(ids))
                        throw YieldToUser("历史编号无效或重复，未派发动作")
                }
                is Deliberation.Revise->{
                    val n=result.note
                    if(n.plan.isBlank() || n.remaining.isBlank() || n.test.isBlank())
                        throw YieldToUser("路线缺少目标或可检验条件，未派发动作")
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    memory.rememberRoute(n)
                    return n
                }
            }
        }
        throw YieldToUser("已查阅历史，尚未形成可检验的下一目标")
    }
    fun needsReview(stalled:Boolean):Boolean{
        val last=active?:return true
        return stalled && last.step<memory.trail.size
    }
    // This is a recall signal, not an assertion that two screens are identical.
    fun repeatedBranch(place:String,target:String):Boolean{
        if(place.isBlank() || target.isBlank())return false
        val at=active?.step?:return false
        return at<memory.trail.size && memory.trail.any{
            it.op in setOf("CLICK","POINT") && it.place==place && it.target==target
        }
    }
}
