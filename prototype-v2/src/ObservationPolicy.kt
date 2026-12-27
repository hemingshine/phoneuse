package demo

// A text-only pass is limited to a well described, single-layer native screen.
// It never carries a point, image-derived state, or image permission across frames.
enum class Scan { NATIVE, FULL, DETAIL }
data class SceneQuality(val named:Int,val anonymous:Int,val actionable:Int,val web:Boolean,
                        val layered:Boolean,val ambiguous:Boolean,val loading:Boolean){
    fun scan(requested:Boolean,detail:Boolean,stalled:Boolean):Scan=when{
        detail->Scan.DETAIL
        requested || stalled || web || layered || ambiguous || loading ->Scan.FULL
        named<3 || actionable==0 || anonymous>named ->Scan.FULL
        else->Scan.NATIVE
    }
}
internal class RecoveryWindow {
    private val attempts=mutableMapOf<Pair<Repair,String>,Int>()
    private val inspected=mutableSetOf<String>()
    private var consecutive=0
    fun reset(){attempts.clear();inspected.clear();consecutive=0}
    fun extraScan(view:String)=inspected.add(view)
    fun blocked(kind:Repair,context:String):Int{
        val key=kind to context
        val n=(attempts[key]?:0)+1
        attempts[key]=n
          if(++consecutive>=6)throw YieldToUser("连续六次调整仍未找到安全操作，已保留进度")
          if(n>=3)throw YieldToUser(when(kind){
              Repair.STALE->"目标区域连续三次变化，旧坐标均已丢弃，未点击"
              Repair.LOCATE->"同一页面三次无法确定目标控件，未尝试相邻位置"
              else->"同一障碍连续出现三次（"+kind+"），已停止重复决策"
          })
        return n
    }
}


// BACK has no coordinate. Keep a stricter fence for edits, layered windows,
// sensitive controls and changes of subject, without comparing live feed rows.
// Normalize only presentation telemetry. Titles, inputs, checked/selected states and
// literal evidence always keep the original value. Never use this as a click permit.
private val progressValue=Regex("""(?:\d{1,2}:\d{2}(?::\d{2})?(?:\s*/\s*\d{1,2}:\d{2}(?::\d{2})?)?|\d{1,3}(?:\.\d+)?[%％])""")
internal data class LayerRow(val id:String,val label:String,val mode:String,val state:ControlState,
                             val item:Boolean=false,val input:String?=null){
    private val action=label.substringBefore('，').substringBefore(',').trim()
    val name=if(Projection.actionMatches(action,label))action else label
    val selected=state.active || state.checked!=null || state.detail.isNotBlank() || !state.enabled
    val title=(id=="name" || id=="title" || id.endsWith("_title") || id=="toolbar_title")
    val protected=mode=="输入" || input!=null || Projection.tab(label) || title && !item || selected ||
        id.contains("dialog",true) || id.contains("popup",true)
    private val mutableReadout=!title && !item && mode!="输入" && input==null &&
        state.checked==null && !state.active && state.enabled && state.role.isBlank() &&
        !Projection.tab(label) && !id.contains("dialog",true) && !id.contains("popup",true)
    val progress=mutableReadout && progressValue.matches(label)
    val semanticState=if(mutableReadout && progressValue.matches(state.detail))state.copy(detail="") else state
    val token=Triple(id,when{
        progress->"<progress>"
        title || mode=="输入"->label
        else->name
    },mode)
    val signature=Triple(token,semanticState,input)

}
internal data class BackLayer(val task:Int,val window:Int,val keyboard:Boolean,val layered:Boolean,
                             val loading:Boolean,val panes:List<String>,val rows:List<LayerRow>){
    private val protected=rows.filter{it.protected && !it.progress}.map{it.signature}
    private val primary=rows.firstOrNull{it.title && !it.item && it.name.length>=2}?.token
    private val anchors=rows.filter{it.name.length>=2 && it.name!="无文字图标" &&
        !timerChange(it.name,it.name)}.map{it.token}.toSet()
    private val controls=rows.filter{it.mode!="读"}.map{it.token}.toSet()
    private val fixedControls=rows.filter{!it.item && it.mode!="读" && !timerChange(it.label,it.label)}.map{it.token}.toSet()
    // A BACK key has no target pixel. Feed children are not navigation layers.
    // A fresh title, changed edit, sheet, selected tab or new fixed action is a veto.
    private val fixed=rows.filterNot{it.item || it.progress}
    private val barriers=rows.filter{it.mode=="输入" || it.input!=null || Projection.tab(it.label) ||
        it.id.contains("dialog",true) || it.id.contains("popup",true) ||
        !it.item && (it.title || it.state.checked!=null || it.state.selected || !it.state.enabled)}
        .map{it.signature}
    private fun sameWindow(b:BackLayer)=task==b.task && window==b.window && keyboard==b.keyboard &&
        layered==b.layered && panes==b.panes && !loading && !b.loading
    fun sameStructure(b:BackLayer)=sameWindow(b) && rows.map{it.signature}==b.rows.map{it.signature}
    fun permitsBack(b:BackLayer):Boolean{
        if(!sameWindow(b) || barriers!=b.barriers || layered || keyboard)return false
        if(sameStructure(b))return true
        if(fixed.any{it.input!=null} || b.fixed.any{it.input!=null})return false
        val common=fixed.map{it.token}.intersect(b.fixed.map{it.token}.toSet())
            .filter{it.second.length>=2 && it.second!="无文字图标"}
        val identity=primary!=null && primary in common || panes.isNotEmpty() && common.size>=2 ||
            common.size>=3 && common.any{it.second.length>=8 && it.third=="读"}
        if(!identity)return false
        val existing=fixed.filter{it.mode!="读"}.map{it.token}.toSet()
        return b.fixed.none{it.mode!="读" && it.token !in existing}
    }
    fun continuous(other:BackLayer):Boolean{
        if(task!=other.task || window!=other.window || layered || other.layered || keyboard || other.keyboard ||
            loading || other.loading || panes!=other.panes || protected!=other.protected || primary!=other.primary ||
            !fixedControls.containsAll(other.fixedControls))return false
        val common=anchors.intersect(other.anchors)
        if(common.size<3 || common.size*3<2*maxOf(anchors.size,other.anchors.size))return false
        val shared=controls.intersect(other.controls)
        if(shared.size<2 || shared.size*4<3*maxOf(controls.size,other.controls.size))return false
        // Generic chrome alone cannot identify the object underneath it.
        return primary!=null && primary in common ||
            common.size>=5 && rows.any{!it.item && it.token in common && it.name.length>=8 && it.mode=="读"}
    }
}

// A changed input is not proof of submission. Require a unique new output
// containing the exact former draft and the same, now empty, editor. The
// verifier must independently confirm the destination and outgoing state.
internal data class OutputCitation(val goal:Int,val serial:Int,val row:Int,val text:String,val proof:String){
    fun resolve(board:ProgressBoard,current:Int,g:Int,id:Int):Finding?{
        if(id!=row || current!=serial || goal!=g || !board.acceptsWrite(g,current) ||
            board.state.checks.getOrNull(g)?.let{it.all || it.count!=1}!=false)return null
        return Finding(g,text,proof,true,serial)
    }
    companion object{
        fun bind(board:ProgressBoard,serial:Int,goal:String,draft:String,empty:Boolean,
                 previous:List<String>,visible:List<String>):OutputCitation?{
            val g=board.focus?:return null
            if(!empty || !board.acceptsWrite(g,serial) || board.state.clock.isNotEmpty() ||
                draft.length !in 2..64 || draft !in goal || draft.any{it.isISOControl()})return null
            val id=visible.indices.singleOrNull{i->
                val line=visible[i]
                draft in line && line !in previous && line.length<=140 && line.none{it.isISOControl()}
            }?:return null
            return OutputCitation(g,serial,id,draft,visible[id])
        }
    }
}

// One speculative capture per unchanged action and goal. A new submission or
// a new focus has a new budget. No action or permission is cached here.
internal class CaptureWindow{
    private val seen=mutableSetOf<String>()
    fun allow(serial:Int,focus:Int?,task:Int,window:Int,viewport:String,perPage:Boolean):Boolean{
        val key="$serial/$focus/$task/$window/"+if(perPage)viewport else "leave"
        return seen.add(key)
    }
}

internal data class ChangeCitation(val goal:Int,val serial:Int,val control:Int,val proof:String,
                                   val owners:Map<Int,String>,val detailEntry:Hop?=null){
    // Collection item IDs are local to one observation. Compare ownership
    // within each snapshot, not the numeric ID across different snapshots.
    fun linked(ownerItem:Int?,controlItem:Int?)=ownerItem==controlItem
    fun resolve(board:ProgressBoard,current:Int,g:Int,owner:Int,state:Int):Finding?{
        if(current!=serial || serial<=0 || g!=goal || g!=board.focus || state!=control ||
            board.state.awaitingReview.isBlank() || board.state.submitted || board.state.clock.isNotBlank())return null
        val criterion=board.state.checks.getOrNull(g)?:return null
        val title=owners[owner]?:return null
        if(!criterion.newOnly || criterion.all || owner==control || title.length !in 2..84 ||
            proof.length !in 1..140 || title.any(Char::isISOControl) || proof.any(Char::isISOControl))return null
        return Finding(g,title,proof,true,serial)
    }
}

