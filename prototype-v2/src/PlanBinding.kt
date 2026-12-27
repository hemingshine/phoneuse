package demo

import org.json.JSONArray

// Only authenticated local component metadata can select an adapter. Unknown tasks use the screen.
internal fun bindRows(entries:Map<String,Target>,input:String,rows:JSONArray):List<Stage>{
    val seen=mutableSetOf<String>()
    return List(rows.length()){i->
        val row=rows.getJSONObject(i)
        require(row.keys().asSequence().all{it in setOf("app","text","objective","success","kind","keyword","limit","filter","strategy","criteria")}){"阶段包含未声明的字段"}
        fun field(k:String,max:Int):String{
            val value=(row.opt(k) as? String)?.trim().orEmpty()
            require(value.length in 1..max){"阶段缺少 $k 或过长"}
            return value
        }
        val key=resolveEntry(entries,(row.opt("app") as? String).orEmpty())
            ?:throw MissingEntry(i+1)
        val t=entries.getValue(key)
        val part=if(rows.length()==1)input else field("text",400)
        require(part in input){"阶段须对应原话中的连续片段"}
        require(seen.add(key+"\n"+part)){"合并同一入口的重复目标"}
        val kind=row.optString("kind","TASK")
        val query=row.optString("keyword","")
        val filter=row.optString("filter","")
        val count=row.optInt("limit",3)
        val simple=kind=="LOOKUP" && query.isNotBlank() && query.length<=64 && query in part &&
            filter.length<=64 && filter in part && count in 1..8 && (query+filter).none{it.isISOControl()}
        if(kind=="SEARCH_ENTRY")require(query.isEmpty() && filter.isEmpty()){"仅进入搜索页不能附带检索词"}
        val route=routeFor(t,kind,(simple || kind=="SEARCH_ENTRY") && t.pkg in profiles && (!t.messages || filter.isBlank()))
        val stage=when(route){
            Route.OPEN->Stage(key,false)
            Route.LOCAL_SEARCH->Stage(key,true,query,if(t.messages)1 else count,filter)
            Route.PAGE->Stage(key,false,part,interactive=true)
        }
        val strategy=(row.opt("strategy") as? String)?.trim().orEmpty().take(160)
        require(!row.has("criteria") || row.opt("criteria") is JSONArray){"验收项须为数组"}
        val checks=if(stage.interactive)row.optJSONArray("criteria").readCriteria().groupQuantities(part) else emptyList()
        stage.copy(objective=field("objective",240),success=field("success",240),source=part,criteria=checks,
            strategy=if(stage.interactive)strategy else "")
    }
}
