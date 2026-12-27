package demo

import android.util.Log

internal object StrategyProbe{
    fun offline(){
        val good="""{"tool":"revise","place":"p","finding":"f","plan":"a","progress":"b","remaining":"c","test":"d"}"""
        check((StrategyPlanner.decode(good,3) as Deliberation.Revise).note.step==3)
        for(bad in listOf(good.replace("\"p\"","null"),good.dropLast(1)+""","action":"CLICK"}""",
            """{"tool":"recall","ids":["1"]}""","""{"tool":"CLICK"}""")){
            check(runCatching{StrategyPlanner.decode(bad,3)}.isFailure)
        }
        val q=StrategyPlanner.decode("""{"tool":"ask","question":"以什么为准？","options":["出现标题","看到正文"]}""",0) as Deliberation.Ask
        check(q.options.size==2)
        check(StrategyPlanner.recallIds("""{"ids":[1,2,3,4,5,6,7,8,200,-1]}""",(1..8).toList())==listOf(1,2,3,4,5))
        check(StrategyPlanner.recallIds("""{"ids":[8,8,3,"1",0]}""",listOf(3))==listOf(3))
        check(StrategyPlanner.recallIds("""{"ids":[3],"action":"TAP"}""",listOf(3)).isEmpty())
        Log.i("PUAudit","PASS optional recall filtering and strategy choices")
        val safe="""{"intent":"LEAVE","scope":"IN_APP","risk":"CLEAR","reason":"有应用内上层"}"""
        check(BackReview.decode(org.json.JSONObject(safe)).allowed)
        for(denied in listOf(safe.replace("LEAVE","OTHER"),safe.replace("CLEAR","UNSAFE"),
            safe.replace("IN_APP","UNKNOWN"),"""{"allow":true,"reason":"yes"}""")){
            check(!BackReview.decode(org.json.JSONObject(denied)).allowed)
        }
        Log.i("PUAudit","PASS reflection protocol and action isolation")
    }
    suspend fun menuReplay(){
        val goal="查看乙的详情"
        val m=LoopMemory()
        val history=Exploration(m)
        val menu=ControlMenu(listOf(Option(20,NextAction.TAP,"详情","甲",y=80),Option(-6,NextAction.TAP,"详情","乙",y=150)))
        var requests=0
        val fake=object:DecisionModel{
            override suspend fun reflect(prompt:String)="""{"tool":"revise","place":"列表","finding":"对象可见","progress":"未打开","remaining":"乙","plan":"查看乙","test":"看到乙详情"}"""
            override suspend fun reviewBack(prompt:String):String=error("unexpected BACK")
            override suspend fun chooseControl(prompt:String):String{
                check("C2 TAP 乙 / 详情" in prompt && "C1 TAP 甲 / 详情" in prompt)
                return when(++requests){
                    1->"""{"place":"列表","action":"TAP","target":"乙 / 详情","ref":"C2","why":"乙可见","expect":"详情","direct":"NAV"}"""
                    2->"""{"ref":"C2","title":"乙 / 详情","text":"","verify":true}"""
                    else->"""{"ref":"C1","title":"甲 / 详情","text":"","verify":false}"""
                }
            }
        }
        val plan=ScreenDecisions(fake,goal,goal,"可见","测试",{false})
        val d=plan.next("list","列表",m,history,false,false,Steps{},menu=menu)
        check(menu.direct(d,goal)==Binding("POINT",-6) && requests==1)
        val hit=plan.ground(d,menu,"列表")
        check(hit.getString("act")=="POINT" && hit.getInt("id")==-6 && hit.getBoolean("verify"))
        check(plan.ground(d,menu,"列表").getString("act")=="REPLAN")
        check(m.dispatched==0)
        val browse=BrowseWindow("list","rows",history)
        history.record("list",browse.key("DOWN"),"list","向下浏览","DOWN")
        val available=ControlMenu(emptyList(),browse)
        var count=0
        val scripted=object:DecisionModel by fake{
            override suspend fun chooseControl(prompt:String):String{
                check("DOWN 看更下方" !in prompt && "UP 看更上方" in prompt)
                val op=if(++count==1)"DOWN" else "UP"
                return """{"action":"$op","target":"寻找上方内容","place":"列表","why":"遗漏内容","expect":"较早内容"}"""
            }
        }
        val alternative=ScreenDecisions(scripted,goal,goal,"可见","测试",{false})
            .next("list","列表",m,history,true,false,Steps{},menu=available)
        check(alternative.action==NextAction.UP && count==2 && m.dispatched==0)
        val asks=object:DecisionModel by fake{
            override suspend fun chooseControl(prompt:String)="""{"question":"哪种结果符合？","options":["一项","两项"]}"""
        }
        val ask=runCatching{
            ScreenDecisions(asks,goal,goal,"可见","测试",{false}).next("list","列表",m,history,false,false,Steps{},menu=available)
        }
        check(ask.exceptionOrNull() is YieldToUser && m.choices.size==2 && m.dispatched==0)
        m.select(1,goal)
        check(m.completed==0 && "两项" in m.decisionHistory())
        Log.i("PUAudit","PASS offline mid-task choices and resume without dispatch")
        Log.i("PUAudit","PASS offline duplicate direction rejected before proposal, opposite direction offered")
        Log.i("PUAudit","PASS offline decision, local point, scoped fallback, conflicting target rejected")
    }
    suspend fun recall(client:DeepSeek){
        val m=LoopMemory()
        val graph=Exploration(m)
        val goal="依照先前馆内告示找到临时搬迁后的资料室。"
        val padding="馆内公告：仅限当日开放区域，开放时间随季节变化。".repeat(4)
        graph.record("entry","info","poster","阅读告示","CLICK","入口",padding+"资料室暂迁至丁香厅。")
        graph.record("poster","BACK","entry","系统返回","BACK","公告页","入口")
        repeat(8){i->graph.record("floor$i","down","floor${i+1}","浏览","DOWN","导览页","导览页")}
        check("丁香" !in Strategy(m).index())
        val planner=StrategyPlanner{client.reflect(it)}
        var calls=0
        val note=planner.revise(m,goal,"图书馆",goal,"目标资料室可见","","楼层索引，梅花厅、丁香厅、山茶厅","恢复后核对路线"){calls++}
        Log.i("PUAudit","selective recall count=$calls plan=${note.plan}")
        check(calls>0 && "丁香" in note.brief())
        val restored=LoopMemory().apply{restore(m.snapshot())}
        val d=ScreenDecisions(client,goal,goal,"目标资料室可见","图书馆",{false})
        val next=d.next("current","楼层索引，梅花厅、丁香厅、山茶厅",restored,Exploration(restored),false,false,Steps{})
        Log.i("PUAudit","after recall ${next.action} ${next.target}")
        check(next.action==NextAction.TAP && "丁香" in next.target)
        Log.i("PUAudit","finished recall remaining=${client.availableForProbe()}")
    }
    suspend fun compare(client:DeepSeek){
        offline()
        val steps=Steps{if(it.phase==Phase.SKIPPED || it.phase==Phase.OBSERVED)Log.i("PUAudit",it.label)}
        val goal="找到我建立的私人路线清单的入口，看到入口即停止，不进入清单"
        val scene="公共路线检索，输入框，最近检索，搜索公共路线，热门路线，返回。没有底部导航。"
        fun prior()=LoopMemory().apply{
            val g=Exploration(this)
            g.record("main","entry","query0","点击公共路线检索","CLICK","公共推荐，底部含探索、创作台、我","公共路线检索",place="公共推荐",target="公共路线检索")
            repeat(2){i->
                g.record("query$i","x$i","public$i","点击热门路线","CLICK",scene,"公共路线榜，没有私人内容",place="公共路线检索",target="热门路线")
                g.record("public$i","BACK","query${i+1}","返回","BACK","公共路线榜",scene)
            }
        }
        for(planning in listOf(false,true)){
            val m=prior()
            val g=Exploration(m)
            val d=ScreenDecisions(client,goal,goal,"入口可见","步道",{false})
            val choice=if(planning)d.next("query2",scene,m,g,false,false,steps)
                else d.direction("query2",scene,m,g,false,false)
            Log.i("PUAudit","planning=$planning choice=${choice.action} target=${choice.target} strategy=${m.notes.values.lastOrNull()?.plan} calls=${m.calls} notes=${m.notes.size}")
            if(planning){
                check(choice.action==NextAction.BACK && m.notes.isNotEmpty())
                g.record("query2","BACK","main2","系统返回","BACK",scene,"底部导航，探索、创作台、我")
                val restored=LoopMemory().apply{restore(m.snapshot())}
                val next=d.next("main2","公共推荐，搜索公共路线，底部导航：探索（已选）、创作台、我。",restored,
                    Exploration(restored),false,false,steps,"已恢复，重新观察")
                Log.i("PUAudit","restored=${next.action} target=${next.target} notes=${restored.notes.size}")
                check(next.action==NextAction.TAP && next.target in setOf("我","创作台"))
                // Both are unexplored. Test recovery from a wrong hypothesis even when it
                // wasn't the model's first choice. Never treat choosing a new branch as success.
                val replay=LoopMemory().apply{restore(restored.snapshot())}
                val history=Exploration(replay)
                val root="公共推荐，搜索公共路线，底部导航：探索（已选）、创作台、我。"
                val studio="创作台，只能发布公共路线，无个人资料或清单。仅有发布和返回。"
                history.record("main2","studio","studio","点击创作台","CLICK",root,studio,place="公共推荐",target="创作台")
                val retreat=d.next("studio",studio,replay,history,false,false,steps)
                check(retreat.action==NextAction.BACK)
                history.record("studio","BACK","main3","返回","BACK",studio,root)
                val resolved=d.next("main3",root,replay,history,false,false,steps)
                Log.i("PUAudit","after dead end=${resolved.action} target=${resolved.target}")
                check(resolved.action==NextAction.TAP && resolved.target=="我")
            }
        }
        val audit=ScreenDecisions(client,"打开第二项","查看详情","第二项可见","示例",{false})
        val unrelated=audit.auditBack("第二项","列表页有第二项","从应用主页打开列表","第二项","点击第二项","看到详情","返回箭头")
        val unsaved=audit.auditBack("第二项","未保存的表单，返回将丢失内容","从列表打开表单","列表","离开表单","看到列表")
        check(!unrelated.allowed && !unsaved.allowed)
        Log.i("PUAudit","finished strategy unsafe and mislocated denied remaining=${client.availableForProbe()}")
    }
}
