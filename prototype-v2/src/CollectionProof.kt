package demo

// The model determines membership and meaning. The phone checks the exact cited
// rows, geometry, and a real scroll observation before admitting an implicit edge.
internal data class EvidenceRow(val label:String,val top:Int,val bottom:Int,val eligible:Boolean=true,val key:String="")
internal data class CollectionPage(val rows:List<EvidenceRow>,val stationary:Boolean=false,
                                  val clearFrom:Int?=null,val forward:Boolean=true){
    fun cite(index:Int):String?=rows.getOrNull(index)?.takeIf{it.eligible}?.label
        ?.takeIf{it.isNotBlank() && it.length<=90 && it!="无文字图标" && it.none(Char::isISOControl)}

    fun members(g:Int,header:Int,indices:List<Int>):List<Finding>{
        val title=cite(header)?:return emptyList()
        if(title.length<2)return emptyList()
        return indices.distinct().take(32).mapNotNull{i->
            val name=cite(i)?:return@mapNotNull null
            if(i==header || name==title)return@mapNotNull null
            Finding(g,name,name,false)
        }
    }

    fun singleScreen(board:ProgressBoard,g:Int,header:Int,indices:List<Int>,facts:List<Finding>):Finding?{
        val c=board.state.checks.getOrNull(g)?:return null
        if(!stationary || forward || clearFrom==null || !c.all || c.newOnly || board.focus!=g ||
            board.state.awaitingReview.isNotBlank() || board.state.submitted || board.state.clock.isNotEmpty())return null
        val list=members(g,header,indices)
        if(list.isEmpty() || list.size!=indices.size || list.map{it.key}.distinct().size!=list.size)return null
        val known=(board.state.results+facts).filter{it.index==g}
        if(known.any{it.boundary in setOf("TOTAL","EMPTY","END") || it.added})return null
        if(known.filter{it.boundary.isEmpty()}.map{it.key}.toSet()!=list.map{it.key}.toSet())return null
        val title=rows[header]
        val items=indices.map{rows[it]}
        if(title.top<0 || title.bottom>items.minOf{it.top} ||
            items.any{it.top<0 || it.bottom<=it.top || it.bottom>clearFrom})return null
        // Repeated rows with the same resource ID are independent evidence that a
        // model may have skipped a member. Do not certify a truncated extraction.
        val keys=items.map{it.key}.filter{it.isNotBlank()}.toSet()
        if(rows.withIndex().any{(i,r)->i!=header && i !in indices && r.eligible &&
                r.key in keys && r.top>=title.bottom && r.label.isNotBlank()})return null
        return Finding(g,title.label,"已核对列表起点和全部可见行，末项下方留白，向下浏览后内容稳定且无继续翻页信号",false,list.size,"FIT")
    }

    companion object{
        // Sample the content area only, excluding system bars. A stationary screen
        // alone, or an empty patch between two rows, is never an end marker.
        fun blankTail(pixel:(Int,Int)->Int):Int?{
            var start=744
            for(y in 743 downTo 80 step 3){
                val base=pixel(16,y)
                var varied=0
                for(x in 16..463 step 3){
                    val p=pixel(x,y)
                    if((0..16 step 8).any{k->kotlin.math.abs(((p shr k) and 255)-((base shr k) and 255))>12} && ++varied>2)break
                }
                if(varied>2)break
                start=y
            }
            return if(744-start>=96)648 else null
        }
    }
}

// A cross-page proof is ephemeral. Every link comes from the same read-only
// list and a confirmed DOWN. Never reconstruct this chain from navigation history.
internal data class ListSlot(val owner:String,val position:Int?,val count:Int?,val up:Boolean,val down:Boolean)
internal data class MemberWindow(val identity:String,val names:List<String>,val first:Int?,val total:Int?,
                                val up:Boolean,val down:Boolean,val headerKey:String="",val headerVisible:Boolean=true,val clippedLeading:Boolean=false){
    val keys=names.map{Finding(0,it,it,false).key.second}
    // A boundary row may be readable in the accessibility tree even though
    // only its first pixels are visible. Require a confirmed prefix plus a
    // contiguous native index for this one row. Final review checks all names.
    fun matchesSeed(cited:List<String>)=cited==names ||
        first==0 && total!=null && cited.size>=2 && cited==names.dropLast(1)
    fun valid()=keys.isNotEmpty() && keys.distinct().size==keys.size && keys.none{it.isBlank()} &&
        (first==null || first>=0) && (total==null || total in 1..126 && (first?:0)+names.size<=total)
}
// Scope is adjudicated independently. Only the current stage can finish here.
internal enum class ListDecision { REJECT, KEEP, FINISH }
internal fun ProgressBoard.listDecision(stable:Boolean,collection:Boolean,complete:Boolean):ListDecision=when{
    !stable || !collection -> ListDecision.REJECT
    missing.isNotEmpty() || state.unverified.isNotEmpty() -> ListDecision.KEEP
    state.checks.size==1 && state.checks.single().all || complete -> ListDecision.FINISH
    else -> ListDecision.KEEP
}

internal data class ListSeed(val header:Int,val ids:List<Int>)

internal class ListWalk private constructor(val g:Int,val title:String,val field:String,val owner:String,
                                           start:MemberWindow,var serial:Int){
    private val members=start.names.toMutableList()
    private val keys=start.keys.toMutableList()
    var last=start
        private set
    var pages=1
        private set
    val size get()=members.size
    val headerKey=start.headerKey
    val indexed get()=last.first!=null
    private val initialSize=start.names.size
    val atEnd get()=pages>1 && size>initialSize && last.up && !last.down && (last.total==null || size==last.total)
    fun append(next:MemberWindow,action:Int):Boolean{
        if(action!=serial+1 || !last.down || next.identity!=last.identity || !next.up ||
            !next.valid() || next.total!=last.total || (next.first!=null)!=indexed)return false
        val overlap=if(indexed)size-checkNotNull(next.first) else
            (minOf(size,next.keys.size) downTo 1).firstOrNull{keys.takeLast(it)==next.keys.take(it)}?:return false
        // Adjacent absolute positions also prove continuity when there is no overlap.
        if(overlap !in 0..minOf(size,next.keys.size) || keys.takeLast(overlap)!=next.keys.take(overlap))return false
        if(next.clippedLeading && overlap==0)return false
        if(next.headerKey!=headerKey || !next.headerVisible && (headerKey.isBlank() || overlap==0))return false
        val fresh=next.keys.drop(overlap)
        if(fresh.any{it in keys} || size+fresh.size>126 ||
            fresh.isEmpty() && (next.down || next.keys.last()!=keys.last()))return false
        keys.addAll(fresh);members.addAll(next.names.drop(overlap))
        pages++;last=next;serial=action
        return true
    }
    fun facts()=members.map{Finding(g,it,it,false)}
    fun compatible(board:ProgressBoard):Boolean{
        val c=board.state.checks.getOrNull(g)?:return false
        if(!c.all || c.newOnly || board.focus!=g || board.state.submitted ||
            board.state.awaitingReview.isNotBlank() || board.state.clock.isNotBlank())return false
        return board.state.results.filter{it.index==g}.all{
            !it.added && when(it.boundary){
                ""->!atEnd || it.key.second in keys
                "START"->true
                "TOTAL"->it.serial>=size && (!atEnd || it.serial==size) && (last.total==null || last.total==it.serial)
                else->false
            }
        }
    }
    fun preview(board:ProgressBoard):ProgressBoard?{
        val edges=boundaries(board)
        if(edges.isEmpty())return null
        // Discard discovery order only after every prior member is accounted for.
        val snapshot=board.state
        val candidate=ProgressBoard()
        candidate.restore(snapshot.copy(results=snapshot.results.filterNot{it.index==g && it.boundary.isBlank()}))
        candidate.accept(facts()+edges)
        return candidate.takeUnless{g in it.missing}
    }
    fun boundaries(board:ProgressBoard):List<Finding>{
        if(!atEnd || !compatible(board))return emptyList()
        val proof=(if(indexed)"列表原生序号从首项连续到第${size}项" else "相邻各屏按末尾和开头重叠衔接，逐项去重共${size}项")+
            if(last.total!=null)"，原生总数一致" else ""
        return listOf(Finding(g,title,"同一列表起点，无向前一页动作",false,0,"START"),
            Finding(g,title,"$proof，已到列表末项且不能继续向下滚动",false,0,"END"))
    }
    companion object{
        fun begin(g:Int,title:String,field:String,owner:String,w:MemberWindow,serial:Int):ListWalk?{
            if(w.clippedLeading || !w.headerVisible || title.isBlank() || field.isBlank() || owner.isBlank() || !w.valid() || w.names.size<2 ||
                w.up || !w.down || w.first!=null && w.first!=0)return null
            return ListWalk(g,title,field,owner,w,serial)
        }
    }
}
