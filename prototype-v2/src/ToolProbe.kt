package demo

import android.graphics.*
import android.util.Log
import android.widget.EditText
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONObject

internal object ToolProbe{
    // Debug instrumentation only. This entry has no Navigator and cannot dispatch a plan.
    suspend fun audit(model:DeepSeek,apps:android.content.pm.PackageManager,data:String){
        try{
            val x=Target("test.one","test.one.Main","应用")
            val directory=mapOf("A" to x)
            val valid="""{"steps":[{"app":"A","kind":"TASK","text":"打开列表并查看详情","objective":"查看详情","success":"详情页可见"}],"reason":""}"""
            check(bindRows(directory,"打开列表并查看详情",IntentPlanner.rows(valid)).single().interactive)
            check(runCatching{IntentPlanner.rows("""{"steps":[],"execute":"bad"}""")}.isFailure)
            var generation=0
            val planned=IntentPlanner.plan("打开列表并查看详情","{}",{
                when(++generation){
                    1->"""{"steps":[],"reason":"没有专用能力"}"""
                    2->valid.replace("\"app\":\"A\"","\"app\":\"outside\"")
                    else->valid
                }
            },{"""{"decision":"READY","reason":""}"""},{bindRows(directory,"打开列表并查看详情",it)},{""})
            check(generation==3 && planned.single().query=="打开列表并查看详情")
            Log.i("PUAudit","PASS protocol metadata, unknown entry, empty plan repair, default page")
            val inbox=Target(Target.MESSAGES,"Inbox","信息")
            val feed=Target(Target.BILI,"Feed","视频")
            val entries=mapOf("A" to x,"M" to inbox,"V" to feed)
            fun single(key:String,kind:String,word:String=""):Stage{
                val row=JSONObject().put("app",key).put("kind",kind).put("keyword",word).put("objective","目标").put("success","依据")
                return bindRows(entries,"查看甲",org.json.JSONArray().put(row)).single()
            }
            check(single("M","SEARCH_ENTRY").let{it.search && it.query.isEmpty()})
            check(single("M","LOOKUP","甲").let{it.search && it.limit==1})
            check(single("M","TASK").interactive)
            check(single("A","LOOKUP","甲").interactive)
            check(single("V","LOOKUP","甲").search && single("V","TASK").interactive)
            check(single("A","OPEN").let{!it.interactive && !it.search})
            val invalid=runCatching{IntentPlanner.plan("查看甲","{}",{"""{"steps":[]}"""},{"""{"decision":"BLOCK","reason":"没有专用控件"}"""},{emptyList()},{""})}
            check(invalid.exceptionOrNull() is YieldToUser)
            Log.i("PUAudit","PASS entry only, local query, privacy, generic query, interaction and blocked-category checks")
            if(data=="startup"){
                val arrow="""{"page":"详情","surface":"page","action":"TAP","target":"返回","owner":"","role":"icon","state":"normal","impact":"NAV","why":"返回上层","expect":"列表","funds":false}"""
                val back=checkNotNull(VisualDecision.decode(arrow,"查看列表"))
                check(back.direction.action==NextAction.BACK && back.control==null)
                check(VisualDecision.decode(arrow.replace("返回","返回首页"),"查看列表")==null)
                Log.i("PUAudit","PASS navigation intent enters BACK review without coordinates")
                val notes=Registry(apps).target("NOTES")
                check(notes.component==Target.NOTES && Registry(apps).target("MESSAGES").messages)
                val tasks=org.json.JSONArray()
                for((app,part) in listOf("A" to "打开列表",notes.label to "写便签","M" to "阅读信息"))
                    tasks.put(JSONObject().put("app",app).put("text",part).put("kind","TASK")
                        .put("objective",part).put("success","可见结果")
                        .put("criteria",org.json.JSONArray().put(JSONObject().put("goal",part).put("count",1))))
                val multi=entries+("NOTES" to notes)
                val input="打开列表，写便签，阅读信息"
                check(bindRows(multi,input,tasks).map{it.app}==listOf("A","NOTES","M"))
                tasks.getJSONObject(1).put("app",JSONObject.NULL)
                var attempts=0
                val missing=runCatching{IntentPlanner.plan(input,"{}",{
                    attempts++;JSONObject().put("steps",tasks).toString()
                },{error("invalid stage passed binding")},{bindRows(multi,input,it)},{""})}.exceptionOrNull()
                check(missing is NeedDetails && attempts==2 && "第2段" in missing.message.orEmpty())
                Log.i("PUAudit","PASS startup: installed entries, multi-stage binding, missing app recovery; no dispatch")
                return
            }
            if(data=="recall"){
                StrategyProbe.recall(model.benchmarkClient(10))
                return
            }
            if(data=="strategy"){
                StrategyProbe.compare(model.benchmarkClient(20))
                return
            }
            if(data=="frames"){
                frameChecks()
                val client=model.benchmarkClient(6)
                val bmp=Bitmap.createBitmap(480,800,Bitmap.Config.ARGB_8888)
                val pen=Paint(Paint.ANTI_ALIAS_FLAG).apply{textSize=22f}
                Canvas(bmp).apply{
                    drawColor(Color.WHITE)
                    drawText("公开资料库 · 推荐",90f,55f,pen)
                    for(i in 1..9){
                        val y=i*74f
                        pen.color=Color.BLACK
                        drawText("路线 $i 「示例」",16f,y+45f,pen)
                        pen.color=Color.BLUE
                        drawRoundRect(300f,y+4,450f,y+56,8f,8f,pen)
                        pen.color=Color.WHITE
                        drawText("查看详情",330f,y+39,pen)
                    }
                }
                for(compact in listOf(false,true,false,true)){
                    try{
                        val result=Perception(client).inspect(bmp,compact)
                        Log.i("PUAudit","frame compact=$compact valid=${result.items.size} hits=${result.items.count{it.box.centerX()>290}}")
                    }catch(e:InvalidFrameDescription){Log.i("PUAudit","frame invalid ${e.category}")}
                }
                Log.i("PUAudit","finished frames remaining=${client.availableForProbe()}")
                return
            }
            if(data=="offline"){
                frameChecks()
                val unclear=runCatching{IntentPlanner.plan("查看甲","{}",{"""{"steps":[]}"""},
                    {"""{"decision":"ASK","reason":"需要哪种信息？","options":["标题","完整内容"]}"""},{emptyList()},{""})}.exceptionOrNull()
                check(unclear is NeedDetails && unclear.options==listOf("标题","完整内容"))
                Log.i("PUAudit","PASS offline initial criteria choices")
                StrategyProbe.offline()
                StrategyProbe.menuReplay()
                val tap=Direction(Destination.LOCAL,"回上层","列表",NextAction.TAP,"返回")
                var audits=0
                suspend fun resolve(act:String,back:Boolean=false,unknown:Boolean=false,allow:Boolean=true)=
                    tap.resolveBack(act,back,unknown,false,false){audits++;allow}
                check(resolve("CLICK",unknown=true)=="BACK")
                check(resolve("BACK_REVIEW")=="BACK")
                check(resolve("POINT",back=true,allow=false)==null)
                check(resolve("CLICK",unknown=true,allow=false)==null)
                check(resolve("CLICK")=="CLICK" && resolve("BACK")==null && audits==4)
                val frame=Bitmap.createBitmap(480,800,Bitmap.Config.ARGB_8888)
                val option=PreviewOption(frame)
                check(!option.selected)
                val anchor=kotlinx.coroutines.CompletableDeferred<Unit>()
                val pair=kotlinx.coroutines.withTimeout(2000){
                    parallelReads({anchor.await();1},{anchor.complete(Unit);2})
                }
                check(pair==1 to 2)
                Log.i("PUAudit","finished offline: missing icon, back review, veto, consent default, parallel barrier; no dispatch")
                return
            }
            if(data=="buttonVision"){
                buttonChecks(model)
                return
            }
            if(data=="parallel"){
                parallel(model.benchmarkClient(6))
                Log.i("PUAudit","finished parallel")
                return
            }
            if(data=="speed" || data=="bindingSpeed"){
                val bindingOnly=data=="bindingSpeed"
                speed(model.benchmarkClient(if(bindingOnly)6 else 8),bindingOnly)
                return
            }
            if(data=="backProtocol"){
                val (old,new)=model.checkBackProtocol()
                Log.i("PUAudit","PASS back protocol old=$old fixed=$new; no dispatch")
                return
            }
            if(data=="route"){
                checkRoute(model)
                return
            }
            val goal=String(android.util.Base64.decode(data,android.util.Base64.DEFAULT),Charsets.UTF_8)
            val plan=Registry(apps).compile(goal,model){true}
            val stage=plan.single()
            check(stage.interactive && !stage.search && stage.query==goal && stage.app.substringBefore("/")==Target.BILI)
            Log.i("PUAudit","PASS plan only, no dispatch. goal="+stage.objective.take(160)+" criteria="+stage.success.take(160))
        }catch(e:Exception){Log.w("PUAudit","FAIL "+e.message?.take(180),e)}
    }
    private suspend fun buttonChecks(model:DeepSeek){
        val name="自由泳入门第一课"
        fun shot(selected:Boolean,count:String):Bitmap{
            val b=Bitmap.createBitmap(480,800,Bitmap.Config.ARGB_8888)
            val c=Canvas(b)
            val p=Paint(Paint.ANTI_ALIAS_FLAG).apply{textSize=22f}
            c.drawColor(Color.WHITE)
            p.color=Color.rgb(36,52,70)
            c.drawRect(0f,0f,480f,260f,p)
            c.drawText(name,20f,312f,p)
            p.textAlign=Paint.Align.CENTER
            listOf("赞","投币","收藏","分享").forEachIndexed{i,label->
                p.color=if(i==2 && selected)Color.rgb(249,78,140) else Color.GRAY
                val x=60f+120*i
                p.textSize=32f
                c.drawText(listOf("♡","◎",if(selected)"★" else "☆","↗")[i],x,412f,p)
                p.textSize=14f
                c.drawText(if(i==2)count else label,x,432f,p)
            }
            return b
        }
        val off=shot(false,"8520")
        val on=shot(true,"8521")
        suspend fun test(first:Bitmap,second:Bitmap?,expected:ButtonReading){
            val panel=ButtonVision.panel(first,second,300,408)
            val reading=ButtonVision.inspect(model,panel,name,"收藏"){Log.i("PUAudit","synthetic "+it.take(300))}
            check(reading==expected){"Expected "+expected+", got "+reading+" "+panel.first+" "+panel.last}
            Log.i("PUAudit","PASS button vision "+reading)
        }
        test(off,null,ButtonReading.OFF)
        test(on,null,ButtonReading.ON)
        test(off,on,ButtonReading.CHANGED)
        test(off,shot(false,"8521"),ButtonReading.UNCHANGED)
        Log.i("PUAudit","finished button vision, synthetic images only, no dispatch")
    }
    private fun frameChecks(){
        val raw="""{"page":"目录","surface":"dialog","controls":["返回|back|10|40|95|110|normal|94||",["标题","item","150",40,300,110,"selected",95,"甲"]]}"""
        val fence=96.toChar().toString().repeat(3)
        val nested="""{"surface":"page","page":"列表","controls":[["详情","BUTTON",[100,200,300,400],"NORMAL",92,"对象",""]] }"""
        check(Perception.parse(JSONObject.quote(nested),480,800).items.single().label=="详情")
        val detail=Perception.parse(nested,480,800)
        val anonymous=NativeControl(3,"无文字图标",Rect(76,220,116,260),"点")
        val named=NativeControl(8,"详情",Rect(45,160,150,325),"点")
        check(detail.merge(listOf(anonymous,named)).keys.single()==8)
        check(detail.merge(listOf(anonymous.copy(box=Rect(0,0,470,400)))).keys.single()<0)
        check(detail.copy(surface="overlay").merge(listOf(named)).keys.single()<0)
        check(detail.merge(listOf(named.copy(mode="输入"))).keys.single()<0)
        val result=Perception.parse(fence+"json\n"+raw+"\n"+fence,480,800)
        check(result.surface=="overlay" && result.items.size==2 && result.items.any{it.state=="selected" && it.subject=="甲"})
        for(bad in listOf(raw.dropLast(2),raw+"xxx",raw.replace("dialog","invalid"),raw.replace("controls","action"))){
            check(runCatching{Perception.parse(bad,480,800)}.isFailure)
        }
        Log.i("PUAudit","PASS alternate frame format, overlay, invalid response rejection")
    }
    private suspend fun parallel(client:DeepSeek){
        val image=Bitmap.createBitmap(480,800,Bitmap.Config.ARGB_8888)
        val canvas=Canvas(image)
        canvas.drawColor(Color.WHITE)
        val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply{textSize=26f;color=Color.BLACK}
        canvas.drawText("山间步道 · 详情",100f,80f,paint)
        canvas.drawText("开放时间  08:00",70f,230f,paint)
        canvas.drawText("返回列表",30f,350f,paint)
        val crop=OutcomeReview.pair(image,image,Rect(50,180,320,255))
        val goal="查看山间步道和海边步道各自的开放时间"
        val detail="山间步道详情，开放时间 08:00，仅有返回列表按钮。海边步道还没有查看。"
        val route="从步道列表进入山间步道详情，列表中有山间步道和海边步道。"
        val decisions=ScreenDecisions(client,goal,goal,"两条时间","示例",{false})
        fun now()=android.os.SystemClock.elapsedRealtime()
        for(concurrent in listOf(false,true)){
            val parser=Perception(client)
            suspend fun verdict()=OutcomeReview.check(client,goal,"$detail 附当前时间区域的对照图。",crop){error("unexpected MET")}
            val start=now()
            val (v,seen)=if(concurrent)parallelReads({verdict()},{parser.inspect(image)}) else verdict() to parser.inspect(image)
            Log.i("PUAudit","concurrent=$concurrent ms=${now()-start} verdict=${v.state} controls=${seen.items.size} cached=${parser.cached(image)===seen}")
        }
        val approved=decisions.auditBack("海边步道",detail,route,"步道列表","第一项已读完，需要回列表找第二项","重新看到步道列表")
        val unrelated=decisions.auditBack("海边步道","当前在列表，两条步道和返回按钮均可见",route,
            "海边步道","点击列表的第二项","进入海边步道详情","返回 [back]")
        Log.i("PUAudit","back allowed=${approved.allowed} mislocated=${unrelated.allowed} remaining=${client.availableForProbe()}")
        check(approved.allowed && !unrelated.allowed)
    }

    // Identical synthetic data for both paths. No Navigator or device content.
    private suspend fun speed(client:DeepSeek,bindingOnly:Boolean){
        val bitmap=Bitmap.createBitmap(480,800,Bitmap.Config.ARGB_8888)
        val canvas=Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply{textSize=26f;color=Color.BLACK}
        canvas.drawText("步道搜索结果",40f,70f,paint)
        val names=listOf("山间步道","海边步道","湖畔步道","林中步道","古城步道")
        names.forEachIndexed{i,name->
            val y=100f+i*130
            paint.color=Color.rgb(24,92,148)
            canvas.drawRoundRect(30f,y,450f,y+96f,12f,12f,paint)
            paint.color=Color.WHITE
            canvas.drawText(name,180f,y+58f,paint)
        }
        val ids=listOf(6,17,21,27,35)
        val nodes=names.mapIndexed{i,name->NativeControl(ids[i],name,Rect(30,100+i*130,450,196+i*130),"点")}
        val desc=nodes.joinToString("\n"){"${it.id} 点 ${it.label} [card] "+it.box.flattenToString()}
        fun now()=android.os.SystemClock.elapsedRealtime()
        val observations=mutableMapOf<Boolean,Inventory>()
        for(fast in listOf(false,true)){
            val start=now()
            if(bindingOnly){
                observations[fast]=Inventory("步道搜索结果",nodes.map{n->
                    SeenControl(n.label,"button",n.box,"normal",98)
                },"page")
                continue
            }
            val raw=Perception(client,fast).inspect(bitmap)
            observations[fast]=raw
            val hits=nodes.count{node->raw.items.any{c->node.label in c.label && node.box.contains(c.box.centerX(),c.box.centerY())}}
            Log.i("PUAudit","perception fast=$fast ms=${now()-start} hits=$hits/5")
        }
        for(fast in if(bindingOnly)listOf(true,false,false,true) else listOf(false,true,true,false)){
            if(client.availableForProbe()<(if(fast)1 else 2))break
            val inventory=observations.getValue(fast)
            val map=inventory.merge(nodes)
            val candidates=nodes.map{n->
                val c=map[n.id]
                BindingCandidate(n.id,n.label,n.mode,c?.label.orEmpty(),c?.role.orEmpty(),c?.subject.orEmpty(),c?.confidence?:0,c?.state.orEmpty(),n.id==6)
            }+map.filterKeys{it<0}.map{(id,c)->BindingCandidate(id,"","",c.label,c.role,c.subject,c.confidence,c.state)}
            val m=LoopMemory().apply{objective="1/1 示例资料库"}
            val graph=Exploration(m)
            graph.record("list","a","detail","点击「山间步道」","CLICK",names.joinToString(),"山间步道详情")
            graph.record("detail","BACK","list","返回上一页","BACK","山间步道详情",names.joinToString(),expected="回到结果页")
            m.rememberState("第一项山间步道的开放时间已核实为8点，第二项尚未查看。")
            val goal="分别打开前两项查看开放时间并汇总"
            val plan=ScreenDecisions(client,goal,"查询两条步道","取得两项的开放时间","示例资料库",{false},fast)
            val start=now()
            val d=plan.direction("list",inventory.scene()+" 系统节点 "+names.joinToString(),m,graph,false,false)
            val split=now()
            val direct=if(fast)directBinding(d,goal,inventory.surface,candidates) else null
            val id=direct?.id?:d.resolve(local={aim->
                m.charge()
                val reply=plan.locate(desc,m,inventory.describe(map),graph.hint("list")+" 本页已点击过的行号 [6]\n唯一允许的动作："+aim,"无")
                if(d.action.permits(reply.optString("act")))reply.optInt("id",-1) else -1
            },direct={-1})
            val ok=d.action==NextAction.TAP && id==17
            Log.i("PUAudit","decision fast=$fast ms=${now()-start} nav=${split-start} local=${direct!=null} calls=${m.calls} id=$id ok=$ok")
        }
        Log.i("PUAudit","finished speed; no dispatch")
    }
    // No live data, Android events, real app handles or task operations in this fixture.
    private suspend fun checkRoute(model:DeepSeek){
        val m=LoopMemory().apply{objective="1/1 示例资料库"}
        val graph=Exploration(m)
        graph.record("list","a","detail","点击「山间步道」","CLICK","山间步道 / 海边步道","山间步道详情")
        graph.record("detail","BACK","list","返回上一页","BACK","山间步道详情","山间步道 / 海边步道",expected="回到结果页")
        m.rememberState("第一项山间步道的开放时间已核实为8点，第二项尚未查看。")
        val scene="步道搜索结果列表，第一项山间步道，第二项海边步道，均可打开。列表中没有开放时间。"
        val plan=ScreenDecisions(model,"分别打开前两项查看开放时间并汇总","查询两条步道","取得两项的开放时间","示例资料库",{false})
        val direction=plan.direction("list",scene,m,graph,false,false)
        val actual=direction.resolve(local={aim->
            plan.locate("6 点 山间步道 [card] 0 140 480 290\n17 点 海边步道 [card] 0 310 480 460",
                m,null,graph.hint("list")+" 本页已点击过的行号 [6]\n唯一允许的动作："+aim,"无")
        },direct={JSONObject().put("act",it.action.name)})
        val action=actual.optString("act")
        val id=actual.optInt("id",-1)
        Log.i("PUAudit","synthetic direction="+direction.destination+" action="+direction.action+" target="+direction.target+" binding=$action id=$id")
        check(direction.destination==Destination.LOCAL && direction.action==NextAction.TAP &&
            direction.action.permits(action) && direction.acceptsTarget(id,mapOf(6 to listOf("山间步道"),17 to listOf("海边步道"))) && action=="CLICK" && id==17)
        Log.i("PUAudit","PASS synthetic route; no dispatch")
    }
    suspend fun planning(model:DeepSeek,apps:android.content.pm.PackageManager){
        val cases=listOf("去b站搜索大模型相关内容并收藏","在B站查找安卓开发，整理2条视频，不要收藏","B站搜索“安卓开发”，整理3个视频，然后信息搜索“快递”","先在哔哩哔哩查找「安卓开发」列出前3条视频，接着去短信里搜「快递」")
        for((i,goal) in cases.withIndex())try{
            val stages=Registry(apps).compile(goal,model){true}
            Log.i("PUIntent","case=$i "+stages)
            when(i){
                0->{
                    val stage=stages.single()
                    check(stage.interactive && stage.query==goal && "收藏" in stage.success)
                    val v=OutcomeReview.check(model,goal,"只搜索了大模型，列出三条视频。没有打开视频，没有收藏操作或已收藏证据。",null)
                    check(v.state!="MET")
                    Log.i("PUIntent","incomplete="+v.state)
                }
                1->check(stages.single().let{it.search && it.query=="安卓开发" && it.limit==2})
                2,3->check(stages.map{it.query}==listOf("安卓开发","快递") && stages.map{it.app.substringBefore("/")}==listOf(Target.BILI,Target.MESSAGES) && stages.all{it.search} && stages.first().limit==3)
            }
            Log.i("PUIntent","PASS $i")
        }catch(e:Exception){Log.w("PUIntent","FAIL $i "+e.message?.take(120),e)}
    }
    fun text(console:Console){
        val field=EditText(console)
        field.setText("旧内容旧内容")
        field.setSelection(2)
        for(value in listOf("安卓开发","fgo","fgo","新词 123")){
            check(field.performAccessibilityAction(AccessibilityNodeInfo.ACTION_SET_TEXT,TextReplace.arguments(value)))
            check(field.text.toString()==value)
        }
        Log.i("PUTools","PASS existing text replacement 4/4")
    }
    suspend fun vision(model:DeepSeek){
        try{
            val b=Bitmap.createBitmap(480,800,Bitmap.Config.ARGB_8888)
            val c=Canvas(b)
            c.drawColor(Color.WHITE)
            val pen=Paint(Paint.ANTI_ALIAS_FLAG).apply{textSize=24f}
            val labels=listOf("返回","搜索","收藏","分享","更多")
            labels.forEachIndexed{i,label->
                val y=70f+i*144
                pen.color=Color.rgb(26,84,120)
                c.drawRoundRect(110f,y,370f,y+72f,16f,16f,pen)
                pen.color=Color.WHITE
                c.drawText(label,216f,y+45,pen)
            }
            val parser=Perception(model)
            val result=parser.inspect(b)
            val copy=b.copy(Bitmap.Config.ARGB_8888,true)
            check(parser.inspect(copy)===result)
            copy.setPixel(1,1,Color.BLACK)
            check(parser.cached(copy)==null)
            val merged=result.merge(listOf(NativeControl(0,"返回",Rect(110,70,370,142),"点")))
            val list=result.describe(merged)
            Log.i("PUTools","Flash "+list)
            val hit=labels.withIndex().count{(i,label)->result.items.any{
                label in it.label && it.box.centerX() in 110..370 && it.box.centerY() in (70+i*144)..(142+i*144)
            }}
            Log.i("PUTools","detected="+result.items.size+" hit="+hit+" cache PASS")
            val answer=JSONObject(model.chooseControl("仅按结构化清单选择搜索按钮，返回 JSON {\"id\":整数}。数据："+list))
            val choice=merged[answer.getInt("id")]
            check(choice!=null && "搜索" in choice.label)
            Log.i("PUTools","PASS Pro choice="+choice.label)
            val bad="""{"page":"a","controls":[["a","icon",10,30,90,110,"normal",91],["b","icon",10,30,90,110,"normal",83],["c","button",1,2,1200,500,"normal",99]]}"""
            check(Perception.parse(bad,480,800).items.single().label=="a")
            Log.i("PUTools","PASS duplicate and invalid controls")
            val dense=Bitmap.createBitmap(480,800,Bitmap.Config.ARGB_8888)
            val canvas=Canvas(dense)
            canvas.drawColor(Color.WHITE)
            pen.color=Color.BLACK;pen.style=Paint.Style.STROKE;pen.strokeWidth=5f
            canvas.drawLine(49f,48f,28f,69f,pen);canvas.drawLine(28f,69f,49f,90f,pen)
            canvas.drawCircle(426f,65f,15f,pen);canvas.drawLine(437f,76f,452f,91f,pen)
            pen.style=Paint.Style.FILL
            canvas.drawText("视频列表",183f,80f,pen)
            for(j in 0..5){
                val y=122f+j*100
                pen.color=Color.DKGRAY
                canvas.drawText("第 "+(j+1)+" 话",36f,y+38,pen)
                pen.color=Color.rgb(26,84,120)
                canvas.drawRoundRect(327f,y,452f,y+56,12f,12f,pen)
                pen.color=Color.WHITE
                canvas.drawText("收藏",365f,y+36,pen)
            }
            val crowded=parser.inspect(dense)
            val hits=(0..5).count{j->crowded.items.any{
                "收藏" in it.label && it.box.centerX() in 327..452 && it.box.centerY() in 122+j*100..178+j*100
            }}
            val icons=crowded.items.filter{it.box.centerY() in 35..99}.map{it.label}
            Log.i("PUTools","dense repeated hits=$hits/6 icons=$icons all="+crowded.describe(crowded.merge(emptyList())))

        }catch(e:Exception){Log.w("PUTools","test failed "+e.message?.take(90),e)}
    }
}

