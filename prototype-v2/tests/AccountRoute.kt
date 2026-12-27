package demo

import android.graphics.Rect
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo as Node
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext

// Narrow test fixture only, deliberately outside src. Real app nodes never reach the model.
// The driver may leave a search activity or activate a bottom tab. Nothing else is executable.
internal object AccountRoute {
    private val public=setOf("首页","我的","动态","推荐","热门","会员购","直播","搜索","搜索历史","历史记录","我的收藏","收藏","收藏夹","我的收藏夹","稍后再看","设置","我的服务","返回","频道","服务","游戏","消息","热门搜索","搜索发现","追番","我的课程","关注","投稿","离线缓存")
    private fun label(n:Node)=if(n.isEditable || n.isPassword) null else
        listOf(n.text,n.contentDescription).map{it?.toString()?.trim()}.firstOrNull{it in public}
    private fun bounds(n:Node)=Rect().also{n.getBoundsInScreen(it)}
    private fun title(s:Screen,search:Boolean):String{
        val items=s.nodes.mapNotNull{n->label(n)?.let{word->
            val r=bounds(n)
            if(!r.intersect(0,0,480,800))null else (if(r.centerY()>680)"底栏" else "")+word+if(n.isSelected)"(已选)" else ""
        }}.distinct()
        return (if(search)"应用内搜索页，系统栈中上一层是应用主界面。" else "应用主界面。")+
            (if(s.keyboard)"输入法可见。" else "")+"已脱敏可见控件 "+items.joinToString()
    }
    suspend fun run(nav:Navigator,target:Target,client:DeepSeek,search:()->Boolean){
        check(target.pkg==Target.BILI)
        val m=LoopMemory()
        val graph=Exploration(m)
        val steps=Steps({nav.guardTarget()}){if(it.phase==Phase.SKIPPED || it.phase==Phase.OBSERVED)Log.i("PUAudit",it.label)}
        val goal="在哔哩哔哩找到我的收藏夹入口，看到入口即停止，不打开收藏夹。"
        val stages=IntentPlanner.plan(goal,"""{"A":"哔哩哔哩"}""",client::interpret,client::chooseControl,
            {bindRows(mapOf("A" to target),goal,it)},{it.joinToString{v->v.objective+" "+v.success+" "+v.strategy}})
        val stage=stages.single()
        check(stage.interactive)
        val plan=ScreenDecisions(client,goal,stage.objective,stage.success,target.label,{false},strategy=stage.strategy)
        var tapped=false
        var returns=0
        repeat(5){
            delay(1000)
            val s=checkNotNull(nav.read(target))
            val fromSearch=search()
            val scene=title(s,fromSearch)
            Log.i("PUAudit","filtered=$scene")
            val key=scene.hashCode().toString()
            val d=plan.next(key,scene,m,graph,false,false,steps)
            Log.i("PUAudit","test action=${d.action} target=${d.target} calls=${m.calls}")
            if(d.action==NextAction.DONE){
                check("收藏" in scene)
                val checked=OutcomeReview.check(client,goal,scene,null)
                check(checked.state=="MET")
                Log.i("PUAudit","finished live verified returns=$returns taps=$tapped remaining=${client.availableForProbe()}")
                return
            }
            val fresh=checkNotNull(nav.read(target))
            check(s.window==fresh.window && s.task==fresh.task && search()==fromSearch && title(fresh,fromSearch)==scene)
            currentCoroutineContext().ensureActive()
            nav.guardTarget()
            val op=when(d.action){
                NextAction.BACK->{
                    check(fromSearch && returns<2 && fresh.nodes.none{it.isEditable && !it.text.isNullOrBlank() && !it.isShowingHintText})
                    check(nav.gesture(target,fresh,"keyevent BACK"))
                    returns++
                    "BACK"
                }
                NextAction.TAP->{
                    check(!fromSearch && !tapped && "收藏" !in scene && d.target in setOf("我的","底栏我的"))
                    val nodes=fresh.nodes.filter{label(it)=="我的" && bounds(it).centerY()>680}
                    val n=nodes.first()
                    val owner=generateSequence(n){it.parent}.take(4).first{it.isClickable}
                    check(owner.refresh() && owner.packageName==target.pkg && owner.windowId==fresh.window &&
                        !owner.isSelected && owner.isVisibleToUser && owner.isEnabled && !owner.isEditable &&
                        bounds(owner).width()<=160 && bounds(owner).centerY()>680 && n.refresh() && label(n)=="我的")
                    nav.guardTarget()
                    check(owner.performAction(Node.ACTION_CLICK))
                    tapped=true
                    "CLICK"
                }
                else->error("test route beyond scope")
            }
            delay(850)
            val after=title(checkNotNull(nav.read(target)),search())
            graph.record(key,op,after.hashCode().toString(),op+" "+d.target,op,scene,after,d.why,d.expect,
                if(scene==after)"未见变化" else "画面变化",place=d.place,target=d.target)
        }
        error("test step limit")
    }
}
