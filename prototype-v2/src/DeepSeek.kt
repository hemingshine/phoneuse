package demo

import android.graphics.Bitmap
import android.util.Base64
import org.json.*
import java.io.ByteArrayOutputStream
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.*

class DeepSeek(private val key:String):ToolPlanner,DecisionModel{
    @Volatile private var probeCalls:Int?=null
    internal fun benchmarkClient(max:Int)=DeepSeek(key).also{it.probeCalls=max}
    internal fun availableForProbe()=probeCalls?:0
    override suspend fun plan(context:ContextView):List<String>{
        val prompt="""你是手机上的工具规划器。根据目标、最近工具回执和现场选择一至四步，预测后续可行工具，第一步必须在当前可用工具内。只返回 {"actions":["工具名"]} 形式的 JSON，无法处理时返回 {"actions":["STOP"]}。
            工具目录 ${context.catalog}
            当前目标 ${context.goal}
            OPEN 仅打开当前目标，TYPE 和 SUBMIT 只用于专用搜索框，不是聊天或发送。关键词由本机保管，不需要你知道。不要对上一阶段再操作。工具集是手机端授权范围，当前可用项是现场可执行的子集。
            之前已执行的工具与回执 ${context.recent}
            现场 ${context.facts}
            目前可用 ${context.available}
            SENT 仅表示已投递，OK 才表示验收。DONE 是已完成阶段。恢复后以当前观察为准，不重复已完成步骤。不要生成参数或用户数据。优先一次规划至多四个连续动作。可预测的后续工具即使暂不可用，也应写入计划，手机每步重查条件。仅在后续依赖未知结果时才缩短。第一个名字必须严格从目前可用集合复制，不能选择其他名字。"""
        val plan=PlanProtocol.parse(request(prompt,null,operation="工具规划"))
        android.util.Log.i("PhoneUse","plan size="+plan.size+" firstAllowed="+(plan.first() in context.available))
        return plan
    }

    suspend fun checkProgress(prompt:String,image:Bitmap?)=request(prompt,image,1600,
        operation=if(image==null)"结果核验" else "视觉验收")
    suspend fun objectives(prompt:String)=request(prompt,null,640,operation="结果核验")
    suspend fun decideFrame(prompt:String,image:Bitmap)=request(prompt,image,900,"deepseek-flash","截图决策")
    suspend fun extractControls(prompt:String,image:Bitmap)=request(prompt,image,4096,"deepseek-flash","截图感知")
    suspend fun interpret(prompt:String)=request(prompt,null,2400,"deepseek-v4-pro","意图规划")
    override suspend fun reflect(prompt:String)=request(prompt,null,1200,"deepseek-v4-pro","全局规划与记忆")
    override suspend fun chooseControl(prompt:String)=request(prompt,null,1600,"deepseek-v4-pro","页面规划与审查")
    suspend fun visual(prompt:String,image:Bitmap)=request(prompt,image,640,operation="视觉验收")
    suspend fun choose(goal:String, options:Set<String>, state:String, image:Bitmap?):String{
        check(key.isNotBlank()){"缺少模型配置"}
        val prompt="你是安卓单步导航助手。任务只允许打开指定页面。选择用户最终要求的标签，即使已经选中也返回该标签。打开时钟后切换到秒表应返回 STOPWATCH，切换到计时器返回 TIMER。"+
            "仅返回一个字段的 JSON 对象，例如 {\"action\":\"OPEN\"}，禁止额外字段或解释。action 字段取以下值之一：$options 或 STOP。无法完成或要求其他动作选 STOP。"+
            "STOPWATCH=秒表，TIMER=计时器，CLOCK=时钟，ALARM=闹钟，SEARCH=打开搜索页，OPEN=打开应用。"+
            "目标已选中时也返回该目标名。当前控件：$state。用户目标："+goal
        return Review.decode(request(prompt,image),options)
    }
    override suspend fun reviewBack(prompt:String)=request(prompt,null,640,"deepseek-v4-pro","返回复核")
    // Instrumentation-only negative control. Uses fixed synthetic data, no device content.
    internal suspend fun checkBackProtocol():Pair<String,String>{
        val fixture=backPrompt("查看列表中前两项","逐项查看","第二项","第一项详情，已读完，无入口可切换条目",
            "列表有两项，从列表进入第一项详情","列表","需回列表打开第二项","看到列表")
        val prior=try{
            post(fixture,null,640,"deepseek-v4-pro","旧版对照")
            "HTTP 200"
        }catch(e:ModelHttpError){e.message.orEmpty()}
        val fixed=JSONObject(reviewBack(fixture))
        val review=BackReview.decode(fixed)
        check(review.allowed)
        return prior to ("HTTP 200 allow="+review.allowed)
    }
    private suspend fun request(prompt:String,image:Bitmap?,limit:Int=96,engine:String="deepseek-flash",
                                operation:String="模型请求")=post(jsonPrompt(prompt),image,limit,engine,operation)
    private suspend fun post(prompt:String,image:Bitmap?,limit:Int,engine:String,operation:String):String{
        check(key.isNotBlank()){"缺少模型配置"}
        currentCoroutineContext().ensureActive()
        synchronized(this){probeCalls?.let{check(it>0){"benchmark call limit"};probeCalls=it-1}}
        return withContext(Dispatchers.IO){send(prompt,image,limit,engine,operation)}
    }
    private suspend fun send(prompt:String,image:Bitmap?,limit:Int,engine:String,operation:String):String{
        val started=android.os.SystemClock.elapsedRealtime()
        val content=JSONArray().put(JSONObject().put("type","text").put("text",prompt))
        if(image!=null){
            val bytes=ByteArrayOutputStream()
            image.compress(Bitmap.CompressFormat.JPEG,82,bytes)
            val url="data:image/jpeg;base64,"+Base64.encodeToString(bytes.toByteArray(),Base64.NO_WRAP)
            content.put(JSONObject().put("type","image_url").put("image_url",JSONObject().put("url",url)))
        }
        val body=JSONObject().put("model",engine)
            .put("messages",JSONArray().put(JSONObject().put("role","user").put("content",content)))
            .put("thinking",JSONObject().put("type","disabled"))
            .put("response_format",JSONObject().put("type","json_object")).put("max_tokens",limit)
        val conn=URL("https://api.deepseek.com/chat/completions").openConnection() as HttpsURLConnection
        val cancel=currentCoroutineContext()[Job]?.invokeOnCompletion{if(it!=null)runCatching{conn.disconnect()}}
        try{
            conn.instanceFollowRedirects=false
            conn.requestMethod="POST";conn.doOutput=true
            conn.connectTimeout=8000;conn.readTimeout=if(limit>1000)55000 else 25000
            conn.setRequestProperty("Authorization","Bearer $key")
            conn.setRequestProperty("Content-Type","application/json")
            currentCoroutineContext().ensureActive()
            val payload=body.toString().toByteArray()
            conn.setFixedLengthStreamingMode(payload.size)
            conn.outputStream.use{it.write(payload)}
            if(conn.responseCode!=200){
                val detail=runCatching{val obj=JSONObject(conn.errorStream.bufferedReader().use{it.readText()})
                    obj.getJSONObject("error").optString("message").take(1024)}.getOrDefault("")
                throw ModelHttpError(conn.responseCode,operation,engine,detail)
            }
            val raw=conn.inputStream.bufferedReader().use{it.readText()}
            val response=JSONObject(raw)
            val usage=response.optJSONObject("usage")
            val elapsed=android.os.SystemClock.elapsedRealtime()-started
            android.util.Log.i("PUPerf","$operation model=$engine ms=$elapsed bytes=${payload.size} input=${usage?.optInt("prompt_tokens",-1)} output=${usage?.optInt("completion_tokens",-1)} cache=${usage?.optInt("prompt_cache_hit_tokens",-1)}")
            val choice=response.getJSONArray("choices").getJSONObject(0)
            if(operation=="截图感知" && choice.optString("finish_reason")=="length")throw InvalidFrameDescription("回复被截断")
            check(choice.getString("finish_reason")=="stop"){"模型回复未完整结束"}
            if(operation=="截图感知" && choice.optJSONObject("message")?.optString("content").isNullOrBlank())
                throw InvalidFrameDescription("空回复")
            return choice.getJSONObject("message").getString("content").also{check(it.isNotBlank()){"模型返回空内容，未执行新动作"}}
        }finally{cancel?.dispose();conn.disconnect()}
    }
}
