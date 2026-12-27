package demo

data class Stage(val app:String,val search:Boolean,val query:String="",val limit:Int=3,val filter:String="",val tab:Boolean=false,val interactive:Boolean=false,
    val objective:String="",val success:String="",val source:String="",val strategy:String="",
    val criteria:List<Criterion> = emptyList(),val alarmTime:String="")
object Review {
    // Accept only a single field. Reject extra parameters, duplicate keys and trailing data.
    fun decode(reply:String,allowed:Set<String>):String{
        val action=Regex("""\s*\{\s*"action"\s*:\s*"([A-Z_]+)"\s*\}\s*""")
            .matchEntire(reply)?.groupValues?.get(1)?:error("模型指令格式越界")
        check(action!="STOP" && action in allowed){"模型停止或建议越界"}
        return action
    }
}
class YieldToUser(message:String):IllegalStateException(message)
class TaskMemory {
    var stages:List<Stage> = emptyList()
    val loop=LoopMemory()
    val collections=mutableMapOf<Int,CollectionRun>()
}
