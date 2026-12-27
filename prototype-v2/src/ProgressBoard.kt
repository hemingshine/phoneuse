package demo

// No platform handles, model permissions or coordinates. The list order defines stable G numbers.
data class Criterion(val description:String,val count:Int=1,val newOnly:Boolean=false,val all:Boolean=false){
    init{ require(description.isNotBlank() && description.length<=512 && count in 1..9999) }
    fun line(index:Int)="G"+(index+1)+" "+description+(if(all)"（全部，需核对覆盖范围）" else " ×"+count)+
        if(newOnly)"（限本次新增，已满足的对象跳过）" else "（核对目标状态，不要求证明本次新增）"
}
// A planner may number interchangeable objects even though the user only
// specified a quantity. Keep genuine positional or heterogeneous goals intact.
internal fun List<Criterion>.groupQuantities(source:String):List<Criterion>{
    val ordinal=Regex("""第([一二两三四五六七八九1-9])(个|条|件|项|份|部|篇|首|张|本|段|次|位)(?:不同的?)?""")
    if(size<2 || ordinal.containsMatchIn(source))return this
    val digits="零一二三四五六七八九"
    val result=mutableListOf<Criterion>()
    var i=0
    while(i<size){
        val first=this[i]
        val match=ordinal.find(first.description)
        if(match==null || match.groupValues[1] !in setOf("一","1") || first.all || first.count!=1 ||
            match.next()!=null){result.add(first);i++;continue}
        val base=ordinal.replace(first.description,"")
        var n=1
        while(i+n<size && n<9){
            val other=this[i+n]
            val m=ordinal.find(other.description)?:break
            if(m.groupValues[1] !in setOf((n+1).toString(),digits[n+1].toString()) ||
                other.copy(description=ordinal.replace(other.description,""))!=first.copy(description=base))break
            n++
        }
        val qty=if(n==2)"[两二2]" else "["+digits[n]+n+"]"
        if(n>1 && base.isNotBlank() && Regex("(?<![0-9一二两三四五六七八九十])"+qty+"\\s*"+match.groupValues[2]).containsMatchIn(source)){
            result.add(first.copy(description=base,count=n))
            i+=n
        }else{result.add(first);i++}
    }
    return result
}
data class Finding(val index:Int,val subject:String,val proof:String,val added:Boolean,val serial:Int=0,val boundary:String=""){
    val key get()=index to (if(boundary.isNotBlank())"@"+boundary else subject.trim().lowercase().replace(Regex("\\s+")," "))
}
enum class Effect { MATCH, MISMATCH, MOVED, DISMISSED, UNCHANGED, UNPROVEN }
enum class Repair { NONE, LOCATE, STALE, BLOCKED, EDGE, NO_EFFECT, WRONG_RESULT, UNPROVEN, BACK_DENIED, FORMAT }
data class Comparison(val action:String,val expected:String,val actual:String,val effect:Effect)
// A dispatched write without a receipt reserves one slot but never counts as success.
data class Unverified(val index:Int,val serial:Int,val action:String,val subject:String,val beforeOff:Boolean=false)
// Only a positive action named by the current addition goal can use this path.
internal fun Criterion.addAction(label:String):String?{
    if(!newOnly || all)return null
    val verb=Projection.actionName(label.substringBefore('，').substringBefore(','))
    if(verb.length !in 2..12 || verb !in description || !Projection.actionMatches(verb,label) ||
        Regex("取消|移除|不再|删除|取关|关闭|撤销").containsMatchIn(verb) ||
        listOf("取消","移除","不要","不再","禁止").any{it+verb in description})return null
    return verb
}
internal fun ProgressBoard.recordVisualChange(serial:Int,subject:String,label:String,reading:ButtonReading):Boolean{
    val i=focus?:return false
    val verb=state.checks[i].addAction(label)?:return false
    if(reading!=ButtonReading.CHANGED || !state.pendingOff || !acceptsWrite(i,serial) ||
        !state.requireReceipt || state.pendingSubject!=subject || subject.length !in 2..100 || handled(i,subject))return false
    accept(listOf(Finding(i,subject,verb+"【视觉核对未选中及点击后回执】",true,serial)))
    if(!confirmed(serial))return false
    pending("")
    resetRecovery()
    return true
}
// A verified list may substitute for a missed toast only with a visual off-state
// baseline and the actual dispatch for that same object and action.
internal fun Unverified.collectionProof(check:Criterion,hop:Hop,list:Criterion):String?{
    if(!beforeOff || !list.all || "收藏" !in list.description || subject.length<2)return null
    val label=when{
        hop.op=="CLICK" && action==hop.action && action.startsWith("点击「")->action.removePrefix("点击「").removeSuffix("」")
        hop.op=="POINT" && action.startsWith("视觉点击 ") && hop.action==action.removePrefix("视觉")->action.removePrefix("视觉点击 ")
        else->return null
    }
    if(check.addAction(label)!="收藏" || hop.appeared.any{Regex("取消收藏|收藏失败|移除收藏|已存在|之前已收藏").containsMatchIn(it)})return null
    return "收藏【点击前画面未选中，点击后在收藏列表找到同一对象】"
}
internal fun Unverified.proof(check:Criterion,hop:Hop):String?{
    if(!beforeOff || hop.op!="CLICK" || hop.action!=action ||
        !action.startsWith("点击「") || subject.length<2)return null
    val label=action.removePrefix("点击「").removeSuffix("」")
    val verb=check.addAction(label)?:return null
    fun matches(text:String)=Projection.sameCounterAction(label,text.substringBefore("【系统"))
    fun active(text:String)="【系统已勾选" in text || "【系统已选中" in text
    if(hop.disappeared.any{matches(it) && active(it)})return null
    val newlyOn=hop.appeared.singleOrNull{matches(it) && active(it)}
    val wasOff=hop.disappeared.singleOrNull{matches(it) && !active(it)}
    val ack=hop.appeared.singleOrNull{it.length<=64 && verb in it &&
        (it.startsWith("已加入") || it.startsWith("已添加到") || it.startsWith(verb+"成功")) &&
        !Regex("失败|未成功|取消|之前|已经存在").containsMatchIn(it)}
    return when{
        !hop.leftWindow && newlyOn!=null && wasOff!=null ->verb+"【未选中变为已选中】"
        ack!=null && (!hop.leftWindow || hop.appeared.any{it.startsWith("修改") && verb in it}) ->verb+"【本次操作后出现回执】"+ack
        else->null
    }
}
internal fun String.resolveTitle(names:List<String>):String?{
    val stem=trimEnd('.','…').trimEnd()
    if(stem==this)return names.singleOrNull{it==this}
    if(stem.length<8)return null
    return names.singleOrNull{it.startsWith(stem)}
}
data class BoardState(
    val checks:List<Criterion> = emptyList(),val results:List<Finding> = emptyList(),
    val comparison:Comparison?=null,val repair:Repair=Repair.NONE,val repeats:Int=0,
    val reason:String="",val awaitingReview:String="",val clock:String="",
    val baseline:Int?=null,val submitted:Boolean=false,val requireReceipt:Boolean=false,
    val unverified:List<Unverified> = emptyList(),val pendingSubject:String="",val pendingOff:Boolean=false
)
class ProgressBoard {
    var state=BoardState()
        private set
    fun restore(saved:BoardState){state=saved}
    fun clear(){state=BoardState()}
    fun begin(checks:List<Criterion>,clock:String){
        if(state.checks.isEmpty())state=state.copy(checks=checks,clock=clock)
        else check(state.checks==checks && state.clock==clock){"阶段目标已变化，请检查任务"}
    }
    val active get()=state.checks.isNotEmpty()
    private fun items(i:Int)=state.results.filter{it.index==i && it.boundary.isBlank()}
    private fun bounds(i:Int)=state.results.filter{it.index==i && it.boundary.isNotBlank()}
    val missing get()=state.checks.indices.filter{i->
        val c=state.checks[i]
        val hits=items(i)
        if(!c.all)hits.size<c.count else{
            val edges=bounds(i).map{it.boundary}
            val empty="EMPTY" in edges && hits.isEmpty()
            val total=bounds(i).singleOrNull{it.boundary=="TOTAL"}?.serial
            val fit=bounds(i).singleOrNull{it.boundary=="FIT"}?.serial
            val complete=if(total!=null)hits.size==total else "END" in edges || !c.newOnly && fit==hits.size
            state.results.size>=128 || !empty && (hits.isEmpty() || "START" !in edges || !complete)
        }
    }
    fun remaining(i:Int)=(state.checks[i].count-items(i).size-state.unverified.count{it.index==i}).coerceAtLeast(0)
    val focus get()=missing.firstOrNull{i->
        val c=state.checks[i]
        (c.all || remaining(i)>0) && (state.unverified.none{it.index<i} ||
            !Regex("上述|刚才|这些|刚刚|成功后|完成后|本次新增的|将其|把它|对应的").containsMatchIn(c.description))
    }
    fun handled(i:Int,subject:String):Boolean{
        if(subject.isBlank())return false
        val key=Finding(i,subject,"",false).key
        return items(i).any{it.key==key} || state.unverified.any{Finding(it.index,it.subject,"",false).key==key}
    }
    fun reserve(serial:Int):Boolean{
        val i=focus?:return false
        val c=state.checks[i]
        if(serial<=0 || state.awaitingReview.isBlank() || confirmed(serial) || c.all ||
            state.unverified.any{it.serial==serial} || remaining(i)<=0)return false
        val row=Unverified(i,serial,state.awaitingReview,state.pendingSubject,state.pendingOff)
        state=state.copy(unverified=state.unverified+row)
        pending("")
        resetRecovery()
        return true
    }
    // Resolve delayed receipts only against a unique name in a different, verified collection.
    fun reconcile(trail:List<Hop>,dispatched:Int,collection:Int):Int{
        val c=state.checks.getOrNull(collection)?:return 0
        if(!c.all || collection in missing || state.unverified.isEmpty())return 0
        val names=items(collection).map{it.subject}
        var count=0
        for(held in state.unverified){
            if(held.index>=collection || confirmed(held.serial))continue
            val index=trail.size-(dispatched-held.serial)-1
            val hop=trail.getOrNull(index)?:continue
            val proof=held.proof(state.checks[held.index],hop)?:held.collectionProof(state.checks[held.index],hop,c)?:continue
            val name=held.subject.resolveTitle(names)?:continue
            if(state.unverified.count{it.index==held.index && it.subject.resolveTitle(names)==name}!=1 ||
                items(held.index).any{it.subject.resolveTitle(names)==name} || state.results.size>=128)continue
            val finding=Finding(held.index,name,proof+"，已核对列表",true,held.serial)
            state=state.copy(results=state.results+finding,unverified=state.unverified-held)
            count++
        }
        return count
    }
    fun unresolvedReport()=buildList{
        state.unverified.forEach{add("待核实 G"+(it.index+1)+" #"+it.serial+" "+it.subject+" "+it.action+"，未重复操作")}
        for(i in missing)if(state.checks[i].all || remaining(i)>0)
            add("未完成 G"+(i+1)+" "+state.checks[i].description)
    }.joinToString("\n")
    fun focusedGoal()=focus?.let{state.checks[it].line(it)}?:"已具备分项证据，只核对总目标"
    fun requirements()=state.checks.mapIndexed{i,c->c.line(i)}.joinToString("\n")
    fun summary(includeExecution:Boolean=true):String=buildString{
        if(!active)return@buildString
        appendLine("阶段条件与独立复核记录。历史结果不能替代当前证据，不重复改变已处理对象。")
        state.checks.forEachIndexed{i,c->
            val hits=items(i)
            appendLine(c.line(i)+" · 已核实 "+hits.size+if(c.all)" · 边界 "+bounds(i).joinToString{it.boundary+" "+it.proof}+
                (if(i in missing)"（未覆盖，保留已确认的成员）" else "（范围证据齐全，核对是否存在冲突）") else " · 缺 "+(c.count-hits.size).coerceAtLeast(0))
            val held=state.unverified.filter{it.index==i}
            if(held.isNotEmpty())appendLine("已投递待核实，严禁重做 "+held.joinToString{it.subject+" "+it.action}+
                "。最多再处理 "+remaining(i)+" 个不同对象。")
            if(hits.isNotEmpty())appendLine(hits.takeLast(6).joinToString(" / "){it.subject+"="+it.proof.take(60)})
        }
        if(state.clock.isNotBlank()){
            appendLine("用户指定闹钟时间 "+state.clock+"，选择器值不等于保存成功。")
            if(state.submitted)appendLine("保存已发送，禁止重发。请核对列表同一条目的时间及开关。")
            state.baseline?.let{appendLine("操作前视区中目标时间条目数 "+it+"，不能据此推断列表其他位置。")}
        }
        if(!includeExecution)return@buildString
        state.comparison?.let{appendLine("最近动作 "+it.action+" 预期 "+it.expected+" 实际 "+it.actual+" 判断 "+it.effect)}
        if(state.repair!=Repair.NONE)appendLine("恢复 "+state.repair+" 连续 "+state.repeats+" 次："+state.reason)
        if(state.awaitingReview.isNotBlank())appendLine("待独立核实，禁止重放 "+state.awaitingReview)
    }
    fun report()=state.results.filter{it.boundary.isBlank() || it.boundary=="EMPTY"}.joinToString("\n"){ "G"+(it.index+1)+" · "+it.subject+if(it.subject==it.proof)"" else " · "+it.proof }
    internal fun canRepairNavigation(g:Int):Boolean{
        val c=state.checks.getOrNull(g)?:return false
        val step=state.comparison?:return false
        if(g!=focus || c.newOnly || c.all || c.count!=1 || state.awaitingReview.isNotBlank() ||
            state.clock.isNotBlank() || state.submitted)return false
        return step.action in setOf("CLICK","POINT") ||
            step.action=="BACK" && step.effect in setOf(Effect.MOVED,Effect.MATCH)
    }
    // Resolve a verifier's row citation against the original observation. The
    // row number is not an identity: repeated rows must still collapse in accept().
    fun citedRow(g:Int,row:Int,visible:List<String>,added:Boolean,serial:Int,nativeName:String?=null):Finding?{
        val c=state.checks.getOrNull(g)?:return null
        val fact=visible.getOrNull(row)?:return null
        // Keep literal brackets in titles. ControlState appends separate metadata.
        if(nativeName!=null && fact!=nativeName && !(fact.startsWith(nativeName+"【") && fact.endsWith("】")))return null
        val name=(nativeName?:fact).trim()
        if(c.all || c.newOnly && !added || name.length !in 1..90 || name=="无文字图标" ||
            fact.length>140 || fact.any(Char::isISOControl) || "系统禁用" in fact ||
            "当前层不可操作" in fact || "来源不一致" in fact)return null
        if(added && (state.awaitingReview.isBlank() || serial<=0 ||
            state.comparison?.effect!=Effect.MATCH))return null
        return Finding(g,name,fact,added,if(added)serial else 0)
    }
    // Only the independent verifier supplies findings. No counter is inferred from clicks.
    // A pending write belongs to one goal and can supply only one addition.
    fun acceptsWrite(g:Int,serial:Int)=serial>0 && g==focus && state.awaitingReview.isNotBlank() &&
        state.results.none{it.added && it.serial==serial}
    fun accept(hits:List<Finding>){
        val next=state.results.associateByTo(linkedMapOf()){it.key}
        for(h in hits){
            val c=state.checks.getOrNull(h.index)?:continue
            if(h.subject.isBlank() || h.proof.isBlank())continue
            if(state.requireReceipt && (!h.added || h.index!=focus || h.boundary.isNotEmpty()))continue
            if(h.boundary.isNotEmpty()){
                if(h.boundary=="FIT"){
                    val rows=next.values.filter{it.index==h.index}
                    if(c.all && !c.newOnly && !h.added && next.size<128 && h.serial>0 &&
                        rows.count{it.boundary.isBlank()}==h.serial && rows.any{it.boundary=="START"} &&
                        rows.none{it.boundary in setOf("TOTAL","EMPTY")})next[h.key]=h
                    continue
                }
                if(c.all && !h.added && h.boundary in setOf("START","END","EMPTY","TOTAL") && next.size<128){
                    if(h.boundary=="TOTAL" && (h.serial !in 1..126 || totalIn(h.proof)!=h.serial))continue
                    if(h.boundary=="EMPTY" && (c.newOnly || next.values.any{it.index==h.index}))continue
                    if(h.boundary=="END" && next.values.none{it.index==h.index && it.boundary=="START"})continue
                    next[h.key]=h
                }
                continue
            }
            if(c.newOnly && !h.added || h.added && state.awaitingReview.isNotBlank() && h.index!=focus)continue
            // One action cannot produce several independently counted additions
            // to the same criterion simply by describing the same object differently.
            if(h.added && (h.serial<=0 || state.unverified.any{it.serial==h.serial || it.index==h.index && it.subject.isNotBlank() && Finding(h.index,it.subject,"",false).key==h.key} || next.values.any{it.added && it.serial==h.serial && it.key!=h.key}))continue
            if(next[h.key]?.added==true)continue
            if(h.key !in next && (next.size>=128 || !c.all && next.values.count{it.index==h.index}+state.unverified.count{it.index==h.index}>=c.count))continue
            if(c.all && h.key !in next){
                next.remove(h.index to "@EMPTY")
                next.remove(h.index to "@END")
                next.remove(h.index to "@FIT")
            }
            next[h.key]=h
        }
        val previous=focus
        state=state.copy(results=next.values.toList())
        if(previous!=focus)resetRecovery()
    }
    fun totalIn(proof:String):Int?=Regex("""(?<![0-9.,])\d+(?![0-9.,])""").findAll(proof).singleOrNull()?.value?.toIntOrNull()
    fun countSummary()=state.checks.mapIndexed{i,c->
        "G"+(i+1)+" "+items(i).size+"/"+(if(c.all)"全部" else c.count.toString())
    }.joinToString(" · ")
    fun collectionEntry(label:String,control:ControlState):Boolean{
        val c=focus?.let{state.checks[it]}?:return false
        if(!c.all || control.checked!=null || control.readOnly || label.length !in 3..24)return false
        return label.startsWith("我的") || label.endsWith("夹") || label.endsWith("列表")
    }
    // Stop an excess toggle at dispatch, before it can affect the account.
    fun completedAction(label:String):Boolean{
        val action=Projection.actionName(label.substringBefore('，').substringBefore(','))
        if(action.isEmpty() || action=="无文字图标")return false
        if(state.unverified.any{remaining(it.index)<=0 && action in state.checks[it.index].description})return true
        return state.results.any{h->
            val c=state.checks[h.index]
            h.added && c.newOnly && !c.all && h.index !in missing &&
                focus?.let{state.checks[it].newOnly && action in state.checks[it].description}!=true &&
                (Projection.actionMatches(action,h.proof.substringBefore('【')) ||
                    action.length>=2 && action in c.description)
        }
    }
    fun pending(label:String,requireReceipt:Boolean=false,subject:String="",beforeOff:Boolean=false){
        state=state.copy(awaitingReview=label.take(120),pendingSubject=subject.take(100),pendingOff=label.isNotBlank() && beforeOff,requireReceipt=label.isNotBlank() && requireReceipt)
    }
    fun confirmed(serial:Int)=state.results.any{it.added && it.serial==serial && it.boundary.isBlank()}
    fun observeBaseline(count:Int){
        if(state.clock.isNotBlank() && state.baseline==null && !state.submitted)state=state.copy(baseline=count)
    }
    fun submitting(){
        check(!state.submitted){"已提交过时间，先检查结果"}
        state=state.copy(submitted=true)
    }
    fun alarmProof(values:List<Boolean?>):Boolean{
        if(true !in values)return false
        if(!state.checks.any{it.newOnly})return true
        val before=state.baseline?:return false
        return state.submitted && values.count{it==true}>before
    }
    // Only used to complete a missing citation on a positive independent verdict.
    // A new-only goal additionally needs a confirmed save and a count increase.
    internal fun alarmCitation(links:List<BoundState>,serial:Int):Finding?{
        val c=state.checks.singleOrNull()?:return null
        if(c.all || c.count!=1 || state.clock.isBlank() || focus!=0 ||
            !alarmProof(links.map{it.value}))return null
        val link=links.singleOrNull{it.value==true && it.control!=null}?:return null
        if(c.newOnly && (serial<=0 || state.awaitingReview.isBlank()))return null
        val proof="时间行 [${link.owner}] ${state.clock}，对应开关行 [${link.control}] 已开启"+
            if(c.newOnly)"，已保存且目标时间开启数超过操作前可见条目数" else ""
        return Finding(0,state.clock,proof,c.newOnly,if(c.newOnly)serial else 0)
    }
    fun recover(kind:Repair,detail:String){
        require(kind!=Repair.NONE)
        state=state.copy(repair=kind,repeats=if(kind==state.repair)state.repeats+1 else 1,reason=detail.take(180))
    }
    fun resetRecovery(){state=state.copy(repair=Repair.NONE,repeats=0,reason="")}
    fun compare(c:Comparison){
        state=state.copy(comparison=c)
        when(c.effect){
            Effect.MATCH,Effect.MOVED->resetRecovery()
            Effect.DISMISSED->recover(Repair.UNPROVEN,"仅收起键盘，先检查实际页面")
            Effect.UNCHANGED->if(c.action=="UP" || c.action=="DOWN")
                recover(Repair.EDGE,"本方向未移动，改查边界、其他方向或入口")
                else recover(Repair.NO_EFFECT,"未观察到预期效果，检查遮挡和目标，禁止盲目重发")
            Effect.MISMATCH->recover(Repair.WRONG_RESULT,"预期条件不符，先校正对象、当前值或层级")
            Effect.UNPROVEN->recover(Repair.UNPROVEN,"画面变化不足以证明预期结果，优先补读实际状态")
        }
    }
}

data class EffectCheck(val kind:String,val text:String=""){
    init{require(kind in setOf("VISIBLE","GONE","ACTIVE","CHANGE","INPUT","SCROLL") &&
        text.length<=80 && (kind !in setOf("VISIBLE","GONE","ACTIVE") || text.isNotBlank()))}
    // Text checks are literal. A change alone never certifies a semantic goal.
    fun assess(before:Set<String>,after:Set<String>,active:Set<String>,changed:Boolean,
               imeClosed:Boolean,typed:Boolean,scrolled:Boolean):Effect{
        if(typed)return Effect.MATCH
        if(imeClosed)return Effect.DISMISSED
        if(kind=="SCROLL")return if(scrolled)Effect.MOVED else Effect.UNCHANGED
        if(kind=="VISIBLE" && text in after && text !in before)return Effect.MATCH
        if(kind=="GONE" && text in before && text !in after && after.isNotEmpty())return Effect.MATCH
        if(kind=="ACTIVE" && text in active)return Effect.MATCH
        if(!changed)return Effect.UNCHANGED
        if(kind=="VISIBLE" && text !in after || kind=="GONE" && text in after || kind=="ACTIVE" && text in after && text !in active)
            return Effect.MISMATCH
        return Effect.UNPROVEN
    }
}

// Narrow guard for a single explicit alarm. Unrelated clock searches, durations and
// complex schedules remain on the normal reviewed path.
const val ALARM_QUESTION="请确认要设置的闹钟时间（24 小时制）"
object AlarmTime {
    private val value=Regex("""(?<![0-9])([01]?[0-9]|2[0-3])(?:[:：]([0-5]\d)|点(?:([0-5]?\d)分?|半|整)?)(?!\d)""")
    private val exclude=Regex("搜索|查找|取消|删除|关闭|分钟后|小时后|视频|教程|如何|怎么")
    private val clauseSplit=Regex("""[，,。；;！!\n]+|然后|之后|接着|最后""")
    private fun fmt(h:Int,m:Int)=h.toString().padStart(2,'0')+":"+m.toString().padStart(2,'0')
    private fun parseClause(text:String):List<String>{
        if("闹钟" !in text || !Regex("设|定|建|添加|调到|调成").containsMatchIn(text) ||
            exclude.containsMatchIn(text))return emptyList()
        val g=text.replace(Regex("([零一二三四五六七八九十两]{1,3})点")){m->
            val v=m.groupValues[1].replace('两','二')
            val nums="零一二三四五六七八九"
            val n=if('十' in v) (v.substringBefore("十").firstOrNull()?.let{nums.indexOf(it)}?:1)*10+
                (v.substringAfter("十").firstOrNull()?.let{nums.indexOf(it)}?:0) else nums.indexOf(v)
            n.toString()+"点"
        }
        val match=value.findAll(g).singleOrNull()?:return emptyList()
        if(g.drop(match.range.last+1).firstOrNull()?.let{it in "零一二三四五六七八九十两"}==true)return emptyList()
        val h=match.groupValues[1].toInt()
        val m=if(match.value.endsWith("半"))30 else (match.groupValues[2]+match.groupValues[3]).toIntOrNull()?:0
        return when{
            h>12 || h==0->listOf(fmt(h,m))
            Regex("下午|傍晚|晚上|晚间|中午").containsMatchIn(g)->listOf(fmt(h%12+12,m))
            Regex("上午|早上|凌晨|清晨|早晨").containsMatchIn(g)->listOf(fmt(h%12,m))
            match.groupValues[1].startsWith('0')->listOf(fmt(h,m))
            else->listOf(fmt(h%12,m),fmt(h%12+12,m))
        }
    }
    fun choices(goal:String):List<String>{
        val clauses=goal.split(clauseSplit).map{it.trim()}.filter{it.isNotEmpty()}
        val alarmClauses=clauses.filter{"闹钟" in it}
        if(alarmClauses.size>1)return emptyList()
        if(alarmClauses.size==1){
            val clause=alarmClauses[0]
            if(exclude.containsMatchIn(clause))return emptyList()
            val parsed=parseClause(clause)
            if(parsed.isNotEmpty())return parsed
        }
        return parseClause(goal)
    }
    fun isCommit(label:String)=Regex("""确认|确定|保存|完成|(?:^|[\s，,/])(好|OK|Save|Done)(?:$|[\s，,/])""",RegexOption.IGNORE_CASE).containsMatchIn(label)
    fun selected(labels:List<String>,hour:String?,minute:String?):String?{
        val exact=labels.mapNotNull{Regex("""^\s*(\d{1,2})[:：]([0-5]\d)\s*$""").matchEntire(it)}
            .map{fmt(it.groupValues[1].toInt(),it.groupValues[2].toInt())}.distinct().singleOrNull()
        val h=hour?.toIntOrNull()
        val m=minute?.toIntOrNull()
        val fields=if(h!=null && h in 0..23 && m!=null && m in 0..59)fmt(h,m) else null
        return if(fields!=null && exact!=null && exact!=fields)null else fields?:exact
    }
}
