package demo

object Projection {
    // Only strip presentation metadata. Never infer that an opposite action
    // (e.g. removing a selection) is equivalent to a positive one.
    private val decoration=Regex("""[（(](?:图标|星标|按钮|icon|button)[）)]$""",RegexOption.IGNORE_CASE)
    private val statistic=Regex("""[\d.]+[万亿kKmM]?(?:个|次|人)?""")
    fun actionName(raw:String)=raw.trim().replace(decoration,"").removeSuffix("按钮").trim()
    fun actionMatches(label:String,title:String):Boolean{
        val action=actionName(label)
        if(action.isBlank() || action=="无文字图标")return false
        if(action.equals(actionName(title),true))return true
        val parts=title.split('，',',',limit=2)
        if(parts.size!=2 || !action.equals(actionName(parts[0]),true))return false
        val tail=parts[1].trim()
        return tail in setOf("按钮","图标","button","icon") || statistic.matches(tail.removeSuffix(action).trim())
    }
    // Preserve visible spellings when a model normalises a name. Never
    // synthesise text or pick one of multiple equivalent native names.
    fun originalLabel(raw:String,labels:List<String>,normalize:(String)->String):String{
        if(raw in labels || raw.isBlank())return raw
        val key=normalize(raw)
        return labels.asSequence().filter{it.length==raw.length}.distinct()
            .filter{normalize(it)==key}.singleOrNull()?:raw
    }
    fun sameCounterAction(before:String,after:String):Boolean{
        val name=before.substringBefore('，').substringBefore(',').trim()
        return before==after || actionMatches(name,before) && actionMatches(name,after)
    }
    data class Button(val id:Int,val title:String,val left:Int,val top:Int,val right:Int,val bottom:Int,val locked:Boolean){
        val x get()=(left+right)/2
        val y get()=(top+bottom)/2
        fun contains(px:Int,py:Int)=px in left until right && py in top until bottom
    }
    // An explicit index is valid only inside this observation. No nearest-neighbour
    // substitute across buttons, and no rebinding between repeated item names.
    fun buttonAt(buttons:List<Button>,label:String,x:Int,y:Int,anchor:Int?):Button?{
        val candidates=buttons.filter{actionMatches(label,it.title)}
        val hit=candidates.filter{it.contains(x,y)}.singleOrNull()
        val target=hit?:candidates.singleOrNull()?.takeIf{
            anchor==it.id && y in it.top until it.bottom
        }?:return null
        if(target.locked || anchor!=null && anchor!=target.id)return null
        if(buttons.any{it.id!=target.id && it.contains(target.x,target.y) &&
                (it.locked || !actionMatches(label,it.title))})return null
        return target
    }
    // A visual icon and its accessibility label may be vertically separated.
    // Only an exact, unique, current native name in the same column may bind.
    fun navigationButton(buttons:List<Button>,label:String,x:Int,y:Int,anchor:Int?):Button?{
        val target=buttons.singleOrNull{it.title==label && label.isNotBlank()}?:return null
        if(target.locked || anchor!=null && anchor!=target.id || x !in target.left until target.right ||
            y !in (target.top-40)..(target.bottom+12))return null
        if(buttons.any{it.id!=target.id && (it.contains(x,y) || it.contains(target.x,target.y))})return null
        return target
    }
    fun conflicting(buttons:List<Button>,label:String,x:Int,y:Int):Boolean{
        val matched=buttons.filter{actionMatches(label,it.title)}
        val under=buttons.filter{it.contains(x,y)}
        return under.any{it.locked || !actionMatches(label,it.title)} ||
            matched.isNotEmpty() && matched.count{it.contains(x,y)}!=1
    }
    fun axis(value:Int,size:Int):Int{
        require(value in 0..1000 && size>0)
        return ((value.toLong()*(size-1)+500)/1000).toInt()
    }
    // Android often appends accessibility position/role metadata to a visible title.
    fun tab(title:String)=Regex("""(?:^|[，,])\s*(?:标签|选项卡|页签|tab)(?:$|[，,])""",RegexOption.IGNORE_CASE).containsMatchIn(title)
    data class Landmark(val id:Int,val title:String,val x:Int,val y:Int,val locked:Boolean)
    // Distinct accessibility children can report the same physical tab. A second
    // location with the same title is ambiguous unless a current-frame reference
    // and the proposed point both identify the same member.
    fun tabAt(rows:List<Landmark>,label:String,x:Int,y:Int,reference:Int?):Landmark?{
        val matches=rows.filter{tab(it.title) && named(label,it.title)}
        val ref=if(reference!=null)matches.singleOrNull{it.id==reference}?:return null else null
        val first=ref?:matches.minByOrNull{kotlin.math.abs(it.x-x)+kotlin.math.abs(it.y-y)}?:return null
        val peers=matches.filter{kotlin.math.abs(first.x-it.x)<=6 && kotlin.math.abs(first.y-it.y)<=6}
        if(peers.any{it.locked})return null
        if(peers.size!=matches.size && (ref==null || kotlin.math.abs(x-first.x)>18 || kotlin.math.abs(y-first.y)>18))return null
        if(ref==null && (kotlin.math.abs(x-first.x)>105 || kotlin.math.abs(y-first.y)>58))return null
        return first
    }
    fun named(label:String,title:String):Boolean{
        val primary=title.substringBefore('，').substringBefore(',').trim()
        return label.isNotBlank() && (label==title || (label==primary || tab(title) && primary=="$label $label") &&
            Regex("""(?:标签|选项卡|页签|按钮|tab|button|\d+之\d+)""",RegexOption.IGNORE_CASE).containsMatchIn(title.drop(primary.length)))
    }
    fun screenPoint(nx:Any?,ny:Any?):Pair<Int,Int>?{
        if(nx !is Int || ny !is Int || nx !in 0..1000 || ny !in 0..1000)return null
        val x=axis(nx,480)
        val y=axis(ny,800)
        return if(x in 6..473 && y in 36..764)x to y else null
    }
    fun stable(x:Int,y:Int,w:Int,h:Int,a:(Int,Int)->Int,b:(Int,Int)->Int):Boolean{
        if(x !in 0 until w || y !in 0 until h)return false
        for(i in maxOf(0,x-24)..minOf(w-1,x+24) step 2)
            for(j in maxOf(0,y-24)..minOf(h-1,y+24) step 2)
                if(a(i,j)!=b(i,j))return false
        return true
    }
    fun input(goal:String,value:String):String?{
        if(value.isBlank() || value.length>64 || value.any{it.isISOControl()})return null
        val index=goal.indexOf(value,ignoreCase=true)
        return if(index<0)null else goal.substring(index,index+value.length)
    }
    fun input(sources:List<String>,value:String):String?{
        if(value.isBlank() || value.length>64 || value.any{it.isISOControl()})return null
        for(source in sources){
            input(source,value)?.let{return it}
        }
        return null
    }
}
