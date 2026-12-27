package demo

internal data class Target(val pkg:String,val entry:String,val label:String){
    val component get()="$pkg/$entry"
    val messages get()=pkg==MESSAGES
    companion object{
        const val MESSAGES="com.google.android.apps.messaging"
        const val NOTES="dev.phoneuse.v2.pad/demo.Notes"
        const val BILI="tv.danmaku.bili"
    }
}

internal class LauncherDirectory(raw:List<Target>){
    private val componentName=Regex("""[a-zA-Z0-9_.]+""")
    private val className=Regex("""[a-zA-Z0-9_.$]+""")
    val entries=raw.asSequence().filter{(it.component==Target.NOTES || it.pkg !in setOf("dev.phoneuse.agent","dev.phoneuse.pad","dev.phoneuse.v2.agent","dev.phoneuse.v2.pad")) &&
        componentName.matches(it.pkg) && className.matches(it.entry)}
        .distinctBy{it.component}.sortedBy{it.component}.map{t->
            t.copy(label=t.label.filterNot{it.isISOControl() || Character.getType(it)==Character.FORMAT.toInt()}
                .trim().take(72).ifEmpty{t.pkg})
        }.toList()
    // Model codes are short-lived. A checkpoint always binds the exact local component.
    val catalog=buildMap<String,Target>{
        for((i,t) in this@LauncherDirectory.entries.withIndex()){
            val alias=when{t.pkg==Target.BILI->"BILI";t.pkg==Target.MESSAGES->"MESSAGES";t.component==Target.NOTES->"NOTES";else->""}
            put(if(alias.isNotEmpty() && alias !in this)alias else "A"+(i+1),t)
        }
    }
    fun restore(key:String)=entries.singleOrNull{it.component==key}
        ?:entries.singleOrNull{it.pkg==key}
        ?:if(key in setOf("BILI","MESSAGES","NOTES"))catalog[key] else null
}

// Only normalize unambiguous values from this device's current launcher inventory.
internal fun resolveEntry(entries:Map<String,Target>,raw:String):String?{
    val name=raw.trim()
    if(name.isEmpty() || name.length>320)return null
    if(name in entries)return name
    return entries.entries.singleOrNull{(code,t)->
        code.equals(name,true) || name==t.label || name==t.pkg || name==t.component
    }?.key
}

internal enum class Route{OPEN,LOCAL_SEARCH,PAGE}

internal fun routeFor(t:Target,kind:String,localSearchAvailable:Boolean):Route{
    require(kind in setOf("OPEN","LOOKUP","TASK","SEARCH_ENTRY")){"请使用 TASK 表达普通页面操作"}
    if(kind=="OPEN")return Route.OPEN
    if(kind in setOf("LOOKUP","SEARCH_ENTRY") && localSearchAvailable)return Route.LOCAL_SEARCH
    // A local yes/no search never silently upgrades to exporting a private screen.
    require(!t.messages || kind=="TASK"){"信息的本机检索需要原文关键词，阅读或操作会话请使用 TASK"}
    return Route.PAGE
}

internal fun pageContinuation(stage:Stage,t:Target,pending:Boolean,submitted:Boolean):Stage?{
    if(!stage.search || stage.interactive || t.messages || pending || submitted ||
        stage.source.isBlank() || stage.app!=t.component)return null
    return stage.copy(search=false,interactive=true,query=stage.source,
        objective="仅按原话检索和整理，不可更改账号状态。"+stage.objective)
}
