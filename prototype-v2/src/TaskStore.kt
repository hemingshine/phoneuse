package demo

import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import java.io.File

// One private, expiring checkpoint. Node references, display handles and tool permits never survive.
class TaskStore(context:Context){
    private val chat=AtomicFile(File(context.noBackupFilesDir,"conversation.v1"))
    private val chatAAD="phoneuse.chat.v1".toByteArray()
    var stages:List<Stage> = emptyList()
    fun history():JSONArray=runCatching{
        if(chat.baseFile.exists())JSONArray(String(open(chat,chatAAD),Charsets.UTF_8)) else JSONArray()
    }.getOrElse{JSONArray()}
    fun append(input:String,steps:List<String>,answer:String){
        val list=history()
        while(list.length()>=24)list.remove(0)
        list.put(JSONArray().put(input).put(JSONArray(steps)).put(answer))
        seal(chat,chatAAD,list.toString().toByteArray())
    }
    fun keepLatest(limit:Int=1){
        val list=history()
        if(list.length()<=limit)return
        val kept=JSONArray()
        for(i in (list.length()-limit).coerceAtLeast(0) until list.length())kept.put(list.get(i))
        seal(chat,chatAAD,kept.toString().toByteArray())
    }
    private fun open(source:AtomicFile,domain:ByteArray):ByteArray{
        val bytes=source.readFully()
        val c=Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE,ModelVault.activeKey,GCMParameterSpec(128,bytes,0,12))
        c.updateAAD(domain)
        return c.doFinal(bytes,12,bytes.size-12)
    }
    private val file=AtomicFile(File(context.noBackupFilesDir,"task.v1"))
    private val aad="phoneuse.task.v1".toByteArray()
    @Synchronized fun clear()=file.delete()
    @Synchronized fun write(goal:String,p:Progress,local:CollectionRun?,valid:()->Boolean){
        if(!valid())return
        val data=JSONObject().put("time",System.currentTimeMillis()).put("goal",goal)
            .put("board",p.board.toJson()).put("alarmAnswer",p.alarmAnswer)
            .put("observations",JSONArray(p.observations)).put("issued",JSONArray(p.issued))
            .put("question",p.question.orEmpty()).put("choices",JSONArray(p.choices)).put("outcomeQuestion",p.outcomeQuestion)
            .put("notes",JSONArray().apply{p.notes.forEach{put(JSONArray(it.fields))}})
            .put("trail",JSONArray().apply{p.trail.forEach{put(JSONArray(it.fields))}})
            .put("history",JSONArray(p.history)).put("done",JSONArray(p.milestones))
            .put("reports",JSONArray(p.reports)).put("partial",p.partial)
            .put("apiHold",p.apiHold?:"").put("pending",p.uncertain?:"").put("calls",p.calls).put("rounds",p.rounds)
            .put("sent",p.dispatched).put("completed",p.completed)
        local?.let{run->
            val rows=JSONArray()
            run.snapshot().forEach{v->rows.put(JSONArray(listOf(v.title,v.author,v.duration)))}
            data.put("videos",rows).put("pages",run.pages).put("submitted",run.submitted)
        }
        p.proof?.let{data.put("scope",it.scope).put("tid",it.task).put("before",JSONArray(it.before))}
        val plan=JSONArray()
        stages.forEach{plan.put(JSONArray(listOf(it.app,it.search,it.query,it.limit,it.filter,it.tab,it.interactive,it.objective,it.success,it.source,it.strategy,it.criteria.jsonCriteria(),it.alarmTime)))}
        data.put("plan",plan)
        seal(file,aad,data.toString().toByteArray())
    }
    private fun seal(file:AtomicFile,aad:ByteArray,plain:ByteArray){
        val c=Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE,ModelVault.activeKey)
        c.updateAAD(aad)
        check(c.iv.size==12)
        val sealed=c.iv+c.doFinal(plain)
        val stream=file.startWrite()
        try{stream.write(sealed);file.finishWrite(stream)}
        catch(e:Exception){file.failWrite(stream);throw e}
    }
    @Synchronized fun read():Triple<String,Progress,CollectionRun?>?{
        if(!file.baseFile.exists())return null
        return try{
            val obj=JSONObject(String(open(file,aad),Charsets.UTF_8))
            check(System.currentTimeMillis()-obj.getLong("time") in 0L..86400000L)
            fun items(name:String)=obj.getJSONArray(name).let{a->List(a.length()){a.getString(it)}}
            val goal=obj.getString("goal")
            val steps=obj.optJSONArray("plan")?.let{a->List(a.length()){i->
                val row=a.getJSONArray(i)
                Stage(row.getString(0),row.getBoolean(1),row.getString(2),row.getInt(3),row.getString(4),row.optBoolean(5),row.optBoolean(6),row.optString(7),row.optString(8),row.optString(9,""),row.optString(10,""),row.optJSONArray(11).readCriteria(),row.optString(12,""))
            }}?:error("旧记录缺少已核准的计划")
            stages=steps
            val done=obj.getInt("completed")
            check(done in 0..steps.size && items("done").size==done)
            val local=if(done<steps.size && obj.has("videos")){
                CollectionRun(steps[done]).apply{
                    pages=obj.getInt("pages")
                    submitted=obj.getBoolean("submitted")
                    val rows=obj.getJSONArray("videos")
                    accept(List(rows.length()){i->
                        val row=rows.getJSONArray(i)
                        Video(row.getString(0),row.getString(1),row.getString(2))
                    })
                }
            }else null
            Triple(goal,Progress(obj.getInt("calls"),obj.getInt("rounds"),obj.getInt("sent"),done,
                obj.getBoolean("partial"),items("history"),items("done"),items("reports"),
                obj.getString("pending").ifEmpty{null},
                if(obj.has("scope"))Receipt(obj.getString("scope"),obj.getInt("tid"),items("before")) else null,
                obj.optJSONArray("trail")?.let{a->List(a.length()){i->
                    val row=a.getJSONArray(i)
                    Hop(List(row.length()){row.getString(it)})
                }}.orEmpty(),if(obj.has("issued"))items("issued") else emptyList(),
                if(obj.has("observations"))items("observations") else emptyList(),
                obj.optString("apiHold","").ifBlank{null},obj.optJSONArray("notes")?.let{a->
                    List(a.length()){i->
                        val row=a.getJSONArray(i)
                        RouteNote(List(row.length()){row.getString(it)})
                    }
                }.orEmpty(),obj.optString("question","").ifBlank{null},
                if(obj.has("choices"))items("choices") else emptyList(),obj.optBoolean("outcomeQuestion"),
                obj.optJSONObject("board")?.readBoard()?:BoardState(),obj.optString("alarmAnswer","")),local)
        }catch(e:Exception){clear();null}
    }
}
