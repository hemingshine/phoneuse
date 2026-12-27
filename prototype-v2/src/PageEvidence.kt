package demo

// Immutable facts from one observation. Never persist view handles or visual permissions.
internal data class FieldFact(
    val key:String,val label:String,val top:Int,val bottom:Int,
    val checked:Boolean?=null,val enabled:Boolean=true,val toggle:Boolean=false,
    val numericInput:String?=null,val selected:Boolean=false,val item:Int?=null
){
    private val id=key.lowercase()
    private val text=label.trim().replace(Regex("\\s+")," ")
    private val unit=unitPattern.matchEntire(text)
    private companion object{
        val unitPattern=Regex("""^(\d{1,2})(?:\s+(\d{1,2}))?\s*(小时|时|分钟|分|hours?|minutes?)$""",RegexOption.IGNORE_CASE)
    }
    val part=when{
        id in setOf("hour","hours","input_hour","input_hours","hour_value","hours_view")->"hour"
        id in setOf("minute","minutes","input_minute","input_minutes","minute_value","minutes_view")->"minute"
        unit!=null && (checked!=null || selected)->if(unit.groupValues[3].lowercase() in setOf("分","分钟","minute","minutes"))"minute" else "hour"
        else->""
    }
    val number=when{
        part.isEmpty()->null
        numericInput!=null->numericInput.toIntOrNull()
        unit!=null->unit.groupValues[1].toIntOrNull()?.takeIf{
            unit.groupValues[2].isEmpty() || unit.groupValues[2].toIntOrNull()==it
        }
        else->text.toIntOrNull()
    }
    val editing get()=checked==true || selected
    fun aligned(other:FieldFact)=maxOf(top,other.top)<minOf(bottom,other.bottom)
}

internal enum class EvidenceStatus { UNKNOWN, CONFLICT, DIFFERENT, MATCH }
internal data class PickerEvidence(
    val present:Boolean,val hour:Int?,val minute:Int?,val editing:String,
    val conflict:Boolean=false,val twelveHour:Boolean=false
){
    val value=if(!conflict && !twelveHour && hour!=null && minute!=null)
        AlarmTime.selected(emptyList(),hour.toString(),minute.toString()) else null
    fun fuse(goal:String,visual:String?=null,confirmed:String?=null):Selection{
        val reads=listOfNotNull(visual,confirmed).distinct()
        val mismatch=reads.any{
            hour!=null && hour!=it.substringBefore(':').toIntOrNull() ||
                minute!=null && minute!=it.substringAfter(':').toIntOrNull()
        }
        val conflictNow=conflict || reads.size>1 || mismatch
        // Never use a model guess alone. A missing component requires a native
        // anchor and two matching reads of the same authorized frame.
        val fallback=visual?.takeIf{it==confirmed && (hour!=null || minute!=null) && timeFormat.matches(it)}
        val actual=if(!present || twelveHour || conflictNow)null else value?:fallback
        val status=when{
            conflictNow->EvidenceStatus.CONFLICT
            actual==null->EvidenceStatus.UNKNOWN
            actual!=goal->EvidenceStatus.DIFFERENT
            else->EvidenceStatus.MATCH
        }
        return Selection(status,actual,actual!=null && value==null)
    }
}
internal data class Selection(val status:EvidenceStatus,val actual:String?,val assisted:Boolean){
    fun explain(goal:String,picker:PickerEvidence):String{
        if(!picker.present)return "闹钟目标 $goal，未进入时间编辑器。需在列表核对同一条目的时间和开启状态。"
        val rule=when(status){
            EvidenceStatus.MATCH->"值已核对，尚未保存。应选清单中的确定或保存，勿重复调整数值。"
            EvidenceStatus.DIFFERENT->"保存受限，仅调整与目标不符的字段。"
            EvidenceStatus.CONFLICT->"保存受限，时间证据冲突。核对表头或切换输入方式，不要重找确定。"
            EvidenceStatus.UNKNOWN->"保存受限，表头读数不完整。核对字段或切换输入方式，不要重找确定。"
        }
        return "时间编辑器 · 目标 $goal · 表头 "+(actual?:"未知")+" · 编辑字段 "+picker.editing+
            "。时分勾选仅代表当前编辑字段。"+rule
    }
}
internal val timeFormat=Regex("""(?:[01]\d|2[0-3]):[0-5]\d""")

// A row's vertical position is only a fallback. Native list boundaries take
// precedence even when two columns or adjacent cards overlap on screen.
internal object EvidenceLinks {
    fun sameItem(a:Int?,b:Int?):Boolean?=if(a==null || b==null)null else a==b
    fun uniqueOwner(candidates:List<Int>,item:(Int)->Int?,control:Int?,named:(Int)->Boolean,
                    aligned:(Int)->Boolean):Int?{
        val eligible=candidates.filter{sameItem(item(it),control)!=false}
        val own=eligible.filter{sameItem(item(it),control)==true}
        val pool=own.ifEmpty{eligible}
        val explicit=pool.filter(named)
        if(explicit.isNotEmpty())return explicit.singleOrNull()
        return if(own.isNotEmpty())own.singleOrNull() else pool.filter(aligned).singleOrNull()
    }
}
internal data class BoundState(val owner:Int,val control:Int?,val value:Boolean?)
internal object PageEvidence{
    fun picker(rows:List<FieldFact>):PickerEvidence{
        val parts=rows.filter{it.part.isNotEmpty()}
        val present=rows.any{"选择时间" in it.label || "timepicker" in it.key.lowercase() ||
            "radial_picker" in it.key || it.label.equals("Select time",true)} ||
            parts.any{it.part=="hour"} && parts.any{it.part=="minute"}
        if(!present)return PickerEvidence(false,null,null,"")
        val twelve=rows.any{it.label.trim().uppercase() in setOf("上午","下午","AM","PM") || it.key in setOf("am_label","pm_label","ampm_layout")}
        // Focus and value are independent. Ignore the dial when a paired header exists.
        val hours=parts.filter{it.part=="hour"}
        val minutes=parts.filter{it.part=="minute"}
        // Numeric cells on the dial can also be checkable. Prefer the paired header.
        val pairs=hours.flatMap{h->minutes.filter{h.aligned(it)}.map{h to it}}
        val chosen=if(pairs.isNotEmpty())pairs.flatMap{listOf(it.first,it.second)} else parts
        val active=chosen.filter{it.editing}.map{it.part}.distinct().singleOrNull()?:"未知"
        val exact=rows.mapNotNull{time.matchEntire(it.label.trim())}
        val hs=(chosen.filter{it.part=="hour"}.mapNotNull{it.number}+exact.map{it.groupValues[1].toInt()}).distinct()
        val ms=(chosen.filter{it.part=="minute"}.mapNotNull{it.number}+exact.map{it.groupValues[2].toInt()}).distinct()
        val bad=hs.size>1 || ms.size>1 || hs.any{it !in 0..23} || ms.any{it !in 0..59} ||
            chosen.any{it.number==null && it.label.firstOrNull()?.isDigit()==true}
        return PickerEvidence(true,hs.singleOrNull(),ms.singleOrNull(),active,bad,twelve)
    }
    private val time=Regex("""(?<!\d)([01]?\d|2[0-3])[:：]([0-5]\d)(?!\d)""")
    // Never combine one alarm's time with an adjacent alarm's switch.
    fun alarms(rows:List<FieldFact>,goal:String)=alarmLinks(rows,goal).map{it.value}
    fun alarmLinks(rows:List<FieldFact>,goal:String):List<BoundState>{
        if(goal.isBlank() || picker(rows).present)return emptyList()
        fun readings(label:String)=time.findAll(label).map{
            it.groupValues[1].padStart(2,'0')+":"+it.groupValues[2]
        }.distinct().toList()
        val times=rows.indices.mapNotNull{i->
            val r=rows[i]
            if(r.toggle || r.label.contains(Regex("""上午|下午|\b[AP]M\b""",RegexOption.IGNORE_CASE)))return@mapNotNull null
            val value=readings(r.label).singleOrNull()?:return@mapNotNull null
            if(!time.matches(r.label.trim()) && !r.key.contains("clock",true) && !r.key.contains("time",true) &&
                time.replace(r.label,"").isNotBlank())return@mapNotNull null
            i to value
        }.distinctBy{(i,t)->listOf(rows[i].item,rows[i].top,rows[i].bottom,t)}.toMap()
        val links=rows.indices.mapNotNull{b->
            val s=rows[b]
            if(!s.toggle || !s.enabled || s.checked==null ||
                s.label.contains(Regex("""上午|下午|\b[AP]M\b""",RegexOption.IGNORE_CASE)))return@mapNotNull null
            val named=readings(s.label)
            if(named.size>1)return@mapNotNull null
            val a=EvidenceLinks.uniqueOwner(times.keys.toList(),{rows[it].item},s.item,
                {times[it]==named.singleOrNull()},{s.aligned(rows[it])})?:return@mapNotNull null
            // A switch naming a different value is a contradiction, never a fallback match.
            if(named.isNotEmpty() && named.single()!=times[a])return@mapNotNull null
            a to b
        }.groupBy({it.first},{it.second})
        return times.filterValues{it==goal}.keys.map{a->
            val b=links[a]?.singleOrNull()
            BoundState(a,b,b?.let{rows[it].checked})
        }
    }
}
