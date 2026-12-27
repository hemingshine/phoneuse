package demo

fun moved(before:List<String>,after:List<String>):Boolean{
    if(before.isEmpty() || after.isEmpty())return false
    fun positions(items:List<String>)=items.associate{it.substringAfter("|") to it.substringBefore("|").toInt()}
    val a=positions(before)
    val b=positions(after)
    val shared=a.keys.intersect(b.keys)
    if(shared.isEmpty())return true
    return shared.any{a.getValue(it)-b.getValue(it)>=48} ||
        (b.keys.last() !in a && b.keys.first()!=a.keys.first())
}

data class Video(val title:String,val author:String,val duration:String)

// Only verified rows enter the local report. The model sees counts, never row text.
class CollectionRun(val goal:Stage) {
    private val rows=linkedMapOf<String,Video>()
    val count get()=rows.size
    fun snapshot()=rows.values.toList()
    @Volatile var undo:Operation<Unit>?=null
    var pages=0
    var submitted=false
    fun accept(videos:List<Video>){
        for(v in videos){
            if(count>=goal.limit)break
            if(v.title.isBlank()||v.author.isBlank()||v.duration.isBlank())continue
            if(!v.title.contains(goal.filter,true))continue
            rows.putIfAbsent(v.title.trim().lowercase(),v)
        }
    }
    fun report():String{
        val header="B站 · 已筛选 $count/${goal.limit} 条视频"
        return (listOf(header)+rows.values.mapIndexed{i,v->"${i+1}. ${v.title}\n${v.author} · ${v.duration}"}).joinToString("\n\n")
    }
}
