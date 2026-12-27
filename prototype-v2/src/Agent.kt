package demo

import kotlinx.coroutines.*

data class Page(val display:Int, val window:Int, val task:Int, val token:String,
                val draft:String, val saved:String)
enum class Action { WRITE, SAVE, DONE }
fun interface Planner { suspend fun next(goal:String, page:Page):Action }
object NotePlanner:Planner {
    fun parse(input:String):String {
        val goal=Regex("""(?:请|帮我)?(?:在)?(?:测试)?便签(?:里|中)?(?:写入|写下|记录|记下|保存)[：: ]?(.{1,60})""")
            .matchEntire(input.trim())?.groupValues?.get(1)
        return requireNotNull(goal?.takeIf { it.isNotBlank() }){"仅支持「在便签写入…」，正文限 60 字"}
    }
    override suspend fun next(goal:String,page:Page)=when {
        page.draft!=goal -> Action.WRITE
        page.saved!=goal -> Action.SAVE
        else -> Action.DONE
    }
}
interface Port {
    fun observe():Page
    suspend fun dispatch(before:Page, action:Action, goal:String)
}
class Agent(private val port:Port, private val planner:Planner=NotePlanner) {
    suspend fun run(goal:String,steps:Steps){
        repeat(4){
            val before=port.observe()
            val action=planner.next(goal,before)
            val expected=when(action){
                Action.WRITE->before.copy(draft=goal)
                Action.SAVE->before.copy(saved=goal)
                Action.DONE->before
            }
            val (kind,label)=when(action){
                Action.WRITE->Kind.WRITE to "写入便签正文"
                Action.SAVE->Kind.SAVE to "保存便签"
                Action.DONE->Kind.CHECK to "核对已保存内容"
            }
            steps.perform(Operation(kind,label,submit={
                check(port.observe()==before){"便签已变化"}
                if(action!=Action.DONE){dispatch();port.dispatch(before,action,goal)}
            },verify={
                for(poll in 1..12){
                    delay(120)
                    val actual=port.observe()
                    if(actual==expected)return@Operation
                    check(actual==before){"便签状态异常"}
                }
                error("无法确认保存结果")
            }))
            if(action==Action.DONE)return
        }
        error("超出动作上限")
    }
}
