package demo

import android.content.Intent
import android.content.pm.PackageManager
import android.view.accessibility.AccessibilityNodeInfo as Node
import android.graphics.Rect
import kotlinx.coroutines.delay
import org.json.JSONObject

internal class Registry(pm:PackageManager){
    private val directory:LauncherDirectory
    init{
        val launch=Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        directory=LauncherDirectory(pm.queryIntentActivities(launch,0).mapNotNull{r->
            val a=r.activityInfo
            if(!a.exported || !a.enabled || !a.applicationInfo.enabled)return@mapNotNull null
            Target(a.packageName,a.name,runCatching{r.loadLabel(pm).toString()}.getOrDefault(a.packageName))
        })
    }
    fun target(key:String)=directory.restore(key)?:throw YieldToUser("已选应用入口已改变，未改用其他应用")
    suspend fun compile(goal:String,model:DeepSeek,clarification:String="",catalogRead:(suspend(String)->Boolean)?=null,ask:suspend(String)->Boolean):List<Stage>{
        val entries=directory.catalog
        check(goal.length in 1..400 && entries.isNotEmpty()){"当前用户没有可启动的桌面应用"}
        val names=JSONObject()
        entries.forEach{(key,t)->names.put(key,t.label)}
        val terms=mutableMapOf<String,String>()
        val masked=Regex("""[「“"]([^」”"]{1,64})[」”"]""").replace(goal){
            var ref="REF"+terms.size
            while(goal.contains(ref) || ref in terms)ref+="0"
            terms[ref]=it.groupValues[1];ref
        }
        if(!(catalogRead?:ask)("交给 DeepSeek Pro 规划并核对下列指令？短引号内容以代号代替。\n"+masked+"\n会发送以下 "+entries.size+" 个桌面入口名称和代号，不上传安装包或应用内容。\n"+entries.values.joinToString{it.label}))
            throw YieldToUser("未发送指令")
        fun expand(text:String)=Regex("REF[0-9]+").replace(text){terms[it.value]?:it.value}
        val bound=IntentPlanner.plan(masked,names.toString(),model::interpret,model::chooseControl,
            bind={rows->bindRows(entries,masked,rows).also{plan->
                for(s in plan){
                    val exhaustive=Regex("(?:返回|列出|整理|汇总|收集|导出).{0,28}(?:全部|所有)|(?:全部|所有).{0,28}(?:返回|列出|整理|汇总|收集|导出)").containsMatchIn(s.source)
                    if(s.interactive)require(s.criteria.isNotEmpty()){"通用页面需要明确的 criteria 验收清单"}
                    if(exhaustive)
                        require(s.interactive && s.criteria.any{it.all}){"要求返回完整集合，请使用 TASK 并设置 all:true"}
                }
            }},describe={plan->
                plan.joinToString("\n"){s->
                    val path=when{
                        s.interactive->"通用页面交互（可逐步操作并验收）"
                        s.search && s.query.isEmpty()->"仅进入搜索页，不输入或提交"
                        s.search && entries.getValue(s.app).messages->"本机检索是否匹配 ${s.query}"
                        s.search->"只读检索 ${s.query}，最多 ${s.limit} 条标题、作者和时长，标题过滤 ${s.filter}"
                        else->"仅打开应用"
                    }
                    JSONObject().put("app",s.app).put("path",path).put("text",s.source)
                        .put("objective",s.objective).put("success",s.success).put("strategy",s.strategy).put("criteria",s.criteria.jsonCriteria()).toString()
                }
            },clarification=clarification)
        val stages=bound.map{s->
            val t=entries.getValue(s.app)
            val original=if(bound.size==1)goal else expand(s.source)
            s.copy(app=t.component,query=if(s.interactive)original else expand(s.query),
                filter=expand(s.filter),objective=expand(s.objective),success=expand(s.success),source=original,strategy=expand(s.strategy),
                criteria=s.criteria.map{it.copy(description=expand(it.description))})
        }
        val summary=stages.joinToString("\n"){
            target(it.app).label+"（"+target(it.app).pkg+"） · "+it.objective+"\n验收依据："+it.success+it.criteria.mapIndexed{i,c->"\n"+c.line(i)}.joinToString("")+"\n"+when{
                it.search && it.query.isEmpty()->"进入搜索页"
                it.search->"搜索「"+it.query+"」"+if(target(it.app).pkg==Target.BILI)" 取 "+it.limit+" 条，标题筛选 "+it.filter.ifEmpty{"不限"} else ""
                it.interactive->"按页面操作「"+it.query+"」"+if(it.strategy.isBlank())"" else "\n路线假设 · "+it.strategy
                it.tab->"切换标签「"+it.query+"」"
                it.query.isNotEmpty()->"向下查找「"+it.query+"」"
                else->"打开"
            }
        }
        if(!ask("请核对目标、数量建议和验收条件。确认后只执行以下步骤，完成后关闭新开的副屏任务。\n"+summary))
            throw YieldToUser("计划未授权")
        return stages
    }
}

private data class InspectPage(val pkg:String,val task:Int?,val window:Int?,val rows:List<String>):Recoverable{
    override fun receipt()=task?.let{Receipt(pkg,it,rows)}
}
internal class InspectTools(private val nav:Navigator,private val t:Target,private val step:Stage,
                            private val state:CollectionRun):ToolPort{
    override suspend fun authorize(reason:String)=nav.authorize(reason)
    override fun autoAllowed(reason:String)=nav.automatic()
    override val goal=if(step.tab)"切换到本地指定的导航标签并检查选中状态" else if(step.query.isEmpty())"打开目标应用" else "在本地寻找用户指定文字，未匹配时向下浏览"
    override val catalog=buildMap{
        put("OPEN","在可信副屏打开目标")
        if(step.tab)put("TAB","切换至已核实的目标导航标签") else if(step.query.isNotEmpty())put("SCROLL","下翻唯一可滚动列表")
    }
    private fun Screen.tab():Node?{
        val tabs=nodes.filter{n->
            n.isEnabled && n.isClickable && !n.isEditable && !n.isPassword && !n.isCheckable &&
                (n.viewIdResourceName?.substringAfter(":id/")?.startsWith("tab_menu_")==true ||
                    n.className?.toString()=="android.app.ActionBar\$Tab")
        }
        if(tabs.size<2 || tabs.count{it.isSelected}!=1)return null
        return tabs.singleOrNull{n->
            n.text?.toString()==step.query || n.contentDescription?.toString()==step.query ||
                nodes.any{it.parent==n && it.text?.toString()==step.query}
        }
    }
    private fun Screen.rows()=nodes.filter{!it.isEditable && !it.isPassword && !it.text.isNullOrBlank()}
        .take(60).map{n->Rect().also{n.getBoundsInScreen(it)}.top.toString()+"|"+n.text.toString().hashCode()}
    override suspend fun observe():Observation{
        val s=nav.read(t)
        val tid=s?.task?:nav.task(t)
        val rev=InspectPage(t.pkg,tid,s?.window,if(step.query.isEmpty())emptyList() else s?.rows().orEmpty())
        fun done(msg:String,partial:Boolean=false)=Observation(rev,"已检查",emptyList(),Evidence(if(step.query.isEmpty())msg else if(partial)"目标未核实" else "指定目标已核实",t.label+" · "+msg,partial))
        if(s==null){
            val tools=if(nav.canLaunch(t))listOf(Tool("OPEN","打开"+t.label,Kind.LAUNCH){nav.launch(t,tid)}) else emptyList()
            return Observation(rev,"目标不可见",tools)
        }
        if(s.nodes.isEmpty())return Observation(rev,"等待加载",emptyList())
        nav.bind(t,s.task)
        if(step.query.isEmpty())return done("已打开并核验应用窗口")
        if(step.tab){
            val node=s.tab()?:return Observation(rev,"等待明确的导航标签",emptyList())
            if(node.isSelected)return done("已选中「"+step.query+"」")
            val rect=Rect().also{node.getBoundsInScreen(it)}
            val tool=Tool("TAB","切换导航标签",Kind.CLICK,t.label+" · 切换到「"+step.query+"」，会改变当前页面。"){
                val page=checkNotNull(nav.read(t))
                val fresh=checkNotNull(page.tab())
                check(page.task==tid && page.window==s.window && fresh==node && !fresh.isSelected &&
                    Rect().also{fresh.getBoundsInScreen(it)}==rect)
                fresh.performAction(Node.ACTION_CLICK)
            }
            return Observation(rev,"目标标签未选中",listOf(tool))
        }
        if(s.nodes.any{!it.isEditable && !it.isPassword && it.text?.contains(step.query,true)==true})
            return done("已找到「"+step.query+"」")
        val list=s.nodes.singleOrNull{it.isEnabled && it.isScrollable && !it.isEditable && !it.isPassword &&
            Node.AccessibilityAction.ACTION_SCROLL_FORWARD in it.actionList}
        if(list==null || state.pages>=7 || rev.rows.isEmpty())return done("已检查的页面未找到「"+step.query+"」",true)
        return Observation(rev,"尚未匹配，已下翻 "+state.pages+" 次",listOf(Tool("SCROLL","下翻并检查文字",Kind.CLICK){
            list.refresh() && list.windowId==s.window && list.isVisibleToUser && list.packageName.toString()==t.pkg &&
                list.performAction(Node.ACTION_SCROLL_FORWARD)
        }))
    }
    override suspend fun verify(ticket:Ticket):String{
        val receipt=when(val r=ticket.revision){is InspectPage->r.receipt();is Receipt->r;else->error("缺少核验依据")}
        repeat(24){
            delay(300)
            val s=nav.read(t)?:return@repeat
            if(receipt!=null)check(receipt.scope==t.pkg && receipt.task==s.task)
            if(s.nodes.isEmpty())return@repeat
            if(ticket.name=="TAB"){
                if(s.tab()?.isSelected!=true)return@repeat
                return "已核实选中状态"
            }
            if(ticket.name=="SCROLL"){
                if(!moved(checkNotNull(receipt).before,s.rows()))return@repeat
                state.pages++
            }
            nav.bind(t,s.task)
            return if(ticket.name=="OPEN")"目标窗口已就绪" else "列表已移动"
        }
        error("页面变化未核验，未重复操作")
    }
}
