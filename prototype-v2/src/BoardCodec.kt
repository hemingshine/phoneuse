package demo

import org.json.JSONArray
import org.json.JSONObject

internal fun List<Criterion>.jsonCriteria()=JSONArray().also{a->
    for(c in this)a.put(JSONObject().put("goal",c.description).put("count",c.count).put("newOnly",c.newOnly).put("all",c.all))
}
internal fun JSONArray?.readCriteria():List<Criterion>{
    val a=this?:return emptyList()
    require(a.length()<=12){"阶段验收项过多"}
    return List(a.length()){i->
        val o=a.optJSONObject(i)?:throw IllegalArgumentException("验收项应为对象")
        require(o.keys().asSequence().all{it in setOf("goal","count","newOnly","all")} &&
            o.opt("goal") is String && (!o.has("count") || o.opt("count") is Int) &&
            (!o.has("all") || o.opt("all") is Boolean) && (!o.has("newOnly") || o.opt("newOnly") is Boolean)){"验收项字段不符"}
        Criterion(o.getString("goal").trim(),o.optInt("count",1),o.optBoolean("newOnly"),o.optBoolean("all"))
    }
}
internal fun BoardState.toJson()=JSONObject().apply{
    put("criteria",checks.jsonCriteria())
    put("results",JSONArray().also{a->for(h in results)a.put(JSONArray(listOf(h.index,h.subject,h.proof,h.added,h.serial,h.boundary)))})
    put("held",JSONArray().also{a->for(h in unverified)a.put(JSONArray(listOf(h.index,h.serial,h.action,h.subject,h.beforeOff)))})
    put("pendingSubject",pendingSubject);put("pendingOff",pendingOff)
    put("clock",clock);put("awaiting",awaitingReview);put("requireReceipt",requireReceipt)
    baseline?.let{put("baseline",it)};put("submitted",submitted)
    put("repair",repair.name);put("repeats",repeats);put("reason",reason)
    comparison?.let{put("comparison",JSONArray(listOf(it.action,it.expected,it.actual,it.effect.name)))}
}
internal fun JSONObject.readBoard():BoardState{
    val checks=optJSONArray("criteria").readCriteria()
    val results=getJSONArray("results")
    val hits=List(results.length()){i->
        val row=results.getJSONArray(i)
        Finding(row.getInt(0),row.getString(1),row.getString(2),row.getBoolean(3),row.optInt(4,0),row.optString(5,""))
    }
    val compare=optJSONArray("comparison")?.let{
        Comparison(it.getString(0),it.getString(1),it.getString(2),Effect.valueOf(it.getString(3)))
    }
    val held=optJSONArray("held")?:JSONArray()
    val unverified=List(held.length()){i->
        val h=held.getJSONArray(i)
        Unverified(h.getInt(0),h.getInt(1),h.getString(2),h.getString(3),h.optBoolean(4,false))
    }
    return BoardState(checks,hits,compare,Repair.valueOf(getString("repair")),getInt("repeats"),
        getString("reason"),getString("awaiting"),getString("clock"),
        optInt("baseline",-1).takeIf{it>=0},optBoolean("submitted",false),optBoolean("requireReceipt",false),unverified,optString("pendingSubject",""),optBoolean("pendingOff",false))
}
