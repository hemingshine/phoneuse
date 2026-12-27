package demo

internal fun jsonPrompt(prompt:String)="只返回符合下述格式的单个 JSON 对象，不添加解释或 Markdown。\n$prompt"

// Never copy provider messages into the log, task store or conversation. They may echo user data.
internal fun failureHint(status:Int,detail:String):String=when{
    status==404->"未找到接口或模型，请检查服务地址和模型名称"
    status==401 || status==403->"认证或访问权限异常，请核对模型配置"
    status==402->"服务余额不足"
    status==429->"服务限流，请稍后继续"
    status==413->"请求过大，需要缩短输入"
    status in setOf(400,422) && detail.contains("json",true) &&
        (detail.contains("message",true) || detail.contains("prompt",true))->"JSON 模式的消息格式不符合要求"
    status in setOf(400,422) && detail.contains("context",true)->"上下文超限，需要缩短输入"
    status==400 || status==422->"模型服务拒绝了请求格式或参数"
    status>=500 || status==408->"模型服务暂时不可用，请稍后继续"
    else->"模型服务拒绝了请求"
}

internal class ModelHttpError(val status:Int,operation:String,engine:String,detail:String):
    Exception("$operation · HTTP $status · ${failureHint(status,detail)}（$engine）"){
    val needsConfirmation get()=status in 400..499 && status !in setOf(408,429)
}
