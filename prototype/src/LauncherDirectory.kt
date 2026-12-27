package demo

internal data class Target(val pkg:String,val entry:String,val label:String){
    val component get()="$pkg/$entry"
    val messages get()=pkg==MESSAGES
    companion object{
        const val MESSAGES="com.google.android.apps.messaging"
        const val BILI="tv.danmaku.bili"
    }
}

internal class LauncherDirectory(raw:List<Target>){
    private val componentName=Regex("""[a-zA-Z0-9_.]+""")
    private val className=Regex("""[a-zA-Z0-9_.$]+""")
    val entries=raw.asSequence().filter{it.pkg!="dev.phoneuse.agent" && it.pkg!="dev.phoneuse.pad" &&
        componentName.matches(it.pkg) && className.matches(it.entry)}
        .distinctBy{it.component}.sortedBy{it.component}.map{t->
            t.copy(label=t.label.filterNot{it.isISOControl() || Character.getType(it)==Character.FORMAT.toInt()}
                .trim().take(72).ifEmpty{t.pkg})
        }.toList()
    // Model codes are short-lived. A checkpoint always binds the exact local component.
    val catalog=buildMap<String,Target>{
        for((i,t) in this@LauncherDirectory.entries.withIndex()){
            val alias=when(t.pkg){Target.BILI->"BILI";Target.MESSAGES->"MESSAGES";else->""}
            put(if(alias.isNotEmpty() && alias !in this)alias else "A"+(i+1),t)
        }
    }
    fun restore(key:String)=entries.singleOrNull{it.component==key}
        ?:entries.singleOrNull{it.pkg==key}
        ?:if(key in setOf("BILI","MESSAGES"))catalog[key] else null
}

internal enum class Route{OPEN,LOCAL_SEARCH,PAGE}

internal fun routeFor(t:Target,kind:String,localSearchAvailable:Boolean):Route{
    require(kind in setOf("OPEN","LOOKUP","TASK","SEARCH_ENTRY")){"请使用 TASK 表达普通页面操作"}
    if(kind=="OPEN")return Route.OPEN
    if(kind in setOf("LOOKUP","SEARCH_ENTRY") && localSearchAvailable)return Route.LOCAL_SEARCH
    require(!t.messages){"系统短信仅支持本机私密检索。请提供明确的检索词。"}
    return Route.PAGE
}

internal fun pageContinuation(stage:Stage,t:Target,pending:Boolean,submitted:Boolean):Stage?{
    if(!stage.search || stage.interactive || t.messages || pending || submitted ||
        stage.source.isBlank() || stage.app!=t.component)return null
    return stage.copy(search=false,interactive=true,query=stage.source,
        objective="仅按原话检索和整理，不可更改账号状态。"+stage.objective)
}
