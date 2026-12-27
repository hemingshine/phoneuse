package demo

// Used only for grouping observations and retries. Never grants an action.
internal fun controlName(raw:String):String{
    val label=raw.substringAfterLast('/').trim().lowercase().removeSuffix("按钮").trim()
    return when(label){
        "确认","确定","ok"->"确定"
        else->label
    }
}

// A menu lives for one observation only. References are not native indices, coordinates,
// history keys or permissions. The phone determines the dispatch path from the source.
internal data class Option(
    val id:Int,val action:NextAction,val name:String,val subject:String="",val native:String="",
    val x:Int=0,val y:Int=0,val role:String="",val cue:String="",val tried:Boolean=false
){
    val title=if(subject.isBlank() || subject==name)name else "$subject / $name"
    fun matches(target:String)=listOf(title,name,native).any{it.isNotBlank() && it.trim().equals(target.trim(),true)} ||
        action==NextAction.TAP && Projection.tab(native) && Projection.named(target,native)
    val operation get()=when(action){
        NextAction.TAP->if(id<0)"POINT" else "CLICK"
        NextAction.TYPE,NextAction.DESELECT->action.name
        else->error("非控件动作")
    }
    fun describe():String=buildString{
        append("$action $title")
        if(native.isNotBlank() && native!=name)append(" (系统:$native)")
        append(" @$x,$y $role $cue")
        if(tried)append(" [本页已试]")
    }.replace('\n',' ').replace('\r',' ').trim()
}

internal class BrowseWindow(private val page:String,private val viewport:String,private val graph:Exploration,
                            private val visible:Boolean=true){
    fun key(op:String)="$op@$viewport"
    fun blocked(op:String)=!visible || graph.blocked(page,key(op)) || graph.blocked(page,op)
    fun hint()=if(!visible)"当前层暂不适合滑动" else listOf("DOWN","UP").filter{blocked(it)}
        .joinToString("、").let{if(it.isEmpty())"" else "本视区已尝试 $it，不重复该方向。"}
}
internal class ControlMenu(options:List<Option>,val browse:BrowseWindow?=null,
                           private val misses:Set<Pair<NextAction,String>> = emptySet()){
    val size get()=items.size
    // The model can name an owner and its control separately. Resolve only a
    // unique observed pair. Unknown owners never get stripped for fallback.
    fun qualified(ref:String,owner:String,name:String):String?{
        val c=items[ref]?:return null
        if(owner.isBlank() || owner!=c.subject || name !in setOf(c.name,c.title))return null
        if(items.values.count{it.action==c.action && it.title==c.title}!=1)return null
        return c.title
    }
    fun repeatedMiss(d:Direction,goal:String,allowedInput:List<String> = listOf(goal))=misses.any{it.first==d.action &&
        controlName(it.second)==controlName(d.target)} && direct(d,goal,allowedInput)==null
    private val items=options.sortedWith(compareBy({it.y},{it.x})).mapIndexed{i,c->"C${i+1}" to c}.toMap()
    fun describe(action:NextAction?=null)=items.entries.filter{action==null || it.value.action==action}
        .joinToString("\n"){(ref,c)->"$ref "+c.describe()}.ifBlank{"无"}
    fun permits(action:NextAction)=when(action){
        NextAction.DOWN,NextAction.UP->browse?.blocked(action.name)!=true
        NextAction.TAP,NextAction.TYPE,NextAction.DESELECT->items.values.any{it.action==action}
        else->true
    }
    fun namesCandidate(d:Direction)=matching(d).isNotEmpty()
    fun conflict(d:Direction):Boolean{
        if(d.action !in setOf(NextAction.TAP,NextAction.TYPE,NextAction.DESELECT))return false
        val entry=items[d.ref]?:return false
        val exact=matching(d)
        return entry.action!=d.action || exact.isNotEmpty() && d.ref !in exact
    }
    private fun matching(d:Direction)=items.filterValues{it.action==d.action && it.matches(d.target)}
    // The first decision may bind only a unique literal name on this frame.
    fun direct(d:Direction,goal:String,allowedInput:List<String> = listOf(goal)):Binding?{
        val exact=matching(d)
        // A ref plus the complete literal title is a single decision. Never use the
        // ref alone to break a true homonym, select an inverse action, or infer text.
        val match=exact.entries.singleOrNull()?:run{
            val chosen=items[d.ref]?:return null
            if(chosen.action!=d.action)return null
            val sameTab=d.action==NextAction.TAP && d.direct=="NAV" && !d.funds &&
                d.ref in exact && exact.isNotEmpty() && exact.values.any{Projection.tab(it.native)} &&
                exact.values.all{!it.tried && it.subject==chosen.subject &&
                    kotlin.math.abs(it.x-chosen.x)<=6 && kotlin.math.abs(it.y-chosen.y)<=6}
            if(sameTab)exact.entries.single{it.key==d.ref} else {
                if(chosen.subject.isBlank() || chosen.title!=d.target)return null
                exact.entries.singleOrNull{it.value.title==d.target}?:return null
            }
        }
        if(d.ref.isNotBlank() && d.ref!=match.key)return null
        val c=match.value
        if(c.tried || d.action==NextAction.DESELECT)return null
        val value=if(d.action==NextAction.TYPE)Projection.input(allowedInput,d.direct)?:return null else ""
        return Binding(c.operation,c.id,value)
    }
    // For descriptions or duplicate names a second, scoped choice must echo the exact
    // option and cannot contradict a literal match or a valid ref in the first decision.
    fun resolve(d:Direction,ref:String,title:String,text:String,goal:String,allowedInput:List<String> = listOf(goal)):Binding?{
        val c=items[ref]?:return null
        if(c.action!=d.action || title!=c.title)return null
        val exact=matching(d)
        if(exact.isNotEmpty() && ref !in exact)return null
        if(d.ref in items && d.ref!=ref)return null
        if(d.ref !in items && items.values.count{it.action==c.action && it.title==c.title}>1)return null
        val value=if(d.action==NextAction.TYPE)Projection.input(allowedInput,text)?:return null else ""
        return Binding(c.operation,c.id,value)
    }
}

internal fun optionFor(id:Int,mode:String,native:String,visual:String,role:String,subject:String,
                       confidence:Int,locked:Boolean,reversible:Boolean,tried:Boolean,x:Int,y:Int,cue:String):Option?{
    if(role=="back" || locked && !reversible)return null
    val named=native.takeUnless{it=="无文字图标"}.orEmpty()
    val name=visual.ifBlank{named}
    if(name.isBlank())return null
    val kind=when{
        id<0->if(role!="input" && confidence>=80 && x in 6..473 && y in 36..764)NextAction.TAP else return null
        reversible->NextAction.DESELECT
        mode=="输入"->NextAction.TYPE
        mode in setOf("点","触") && (named.isNotBlank() || confidence>=80)->NextAction.TAP
        else->return null
    }
    return Option(id,kind,name,subject,named,x,y,role,cue,tried)
}
