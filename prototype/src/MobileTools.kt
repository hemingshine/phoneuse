package demo

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo as Node
import kotlinx.coroutines.delay

// Resource paths stay in the adapter. No untrusted UI text is copied to ContextView.
internal data class SearchProfile(val title:String,val button:String,val input:String,val list:Boolean)
internal val profiles=mapOf(
    Target.BILI to SearchProfile("B站","expand_search","search_src_text",true),
    Target.MESSAGES to SearchProfile("信息","action_zero_state_search","zero_state_search_box_auto_complete",false)
)

private data class Revision(val display:Int,val pkg:String,val task:Int?,val window:Int?,
                            val anchors:List<String>,val value:String?,val rows:List<String>):Recoverable{
    override fun receipt()=task?.let{Receipt(pkg,it,rows)}
}
internal class MobileTools(private val nav:Navigator,private val target:Target,
                           private val stage:Stage,private val collected:CollectionRun):ToolPort {
    override suspend fun authorize(reason:String)=nav.authorize(reason)
    override fun autoAllowed(reason:String)=Approval.automatic(nav.automatic(),reason)
    private val profile=profiles.getValue(target.pkg)
    private val term=stage.query
    private val list=profile.list
    override val goal=profile.title+" · "+when{
        !stage.search->"打开应用"
        term.isEmpty()->"进入搜索页"
        list->"检索指定关键词并收集 ${stage.limit} 条合格视频，去重，结果不足时继续翻页"
        else->"在专用搜索框检索本机指定关键词，确认匹配或无结果"
    }
    override val catalog=buildMap{
        put("OPEN","打开应用，预计出现搜索入口")
        if(stage.search)put("SEARCH","点击搜索入口，预计出现可编辑的空搜索框")
        if(term.isNotEmpty()){
            put("TYPE","搜索框可编辑时填写本地关键词，预计可提交")
            put("SUBMIT","填写后提交搜索，提交后先读取结果再决定是否翻页")
            if(list)put("SCROLL","下翻结果列表以收集更多")
        }
    }
    private fun Screen.field()=nodes.singleOrNull{it.isEditable && !it.isPassword && it.isEnabled &&
        it.viewIdResourceName==target.pkg+":id/"+profile.input}
    private fun Node.key()=viewIdResourceName?.substringAfter(":id/")
    private fun Screen.find(name:String)=nodes.singleOrNull{it.viewIdResourceName==target.pkg+":id/"+name}
    private fun Screen.results()=find("search_result_layout")!=null && find("search_fake_text")?.text?.toString()==term
    private fun Screen.messageResult():String?{
        if(field()?.text?.toString()!=term)return null
        if(find("zero_state_search_no_results_text")!=null)return "信息 · 未找到匹配消息"
        if(nodes.any{it.key() in setOf("message_snippet","search_result_snippet","message_text","conversation_snippet","search_result_text") &&
            it.text?.toString()?.contains(term,true)==true})return "信息 · 已找到匹配消息，未保存正文"
        return null
    }
    // Scroll evidence is independent from eligibility for the user's report.
    private fun Screen.markers():List<String>{
        val list=find("recycler_view")?:return emptyList()
        return nodes.filter{it.key()=="title" && it.parent?.parent==list}.mapNotNull{node->
            val title=node.text?.toString()?.trim()?.takeIf{it.isNotEmpty()}?:return@mapNotNull null
            val rect=Rect().also{node.getBoundsInScreen(it)}
            rect.top.toString()+"|"+title.take(140)
        }
    }
    private fun Screen.videos():List<Video>{
        val list=find("recycler_view")?:return emptyList()
        return nodes.filter{it.key()=="title" && it.parent?.parent==list}.mapNotNull{title->
            val row=title.parent?:return@mapNotNull null
            if(row.key()=="ad_tint_frame")return@mapNotNull null
            val group=nodes.filter{it.parent==row || it.parent?.parent==row}
            if(group.any{it.key()=="ad_tint_frame" || it.text?.toString()=="广告"})return@mapNotNull null
            fun value(id:String)=group.singleOrNull{it.key()==id}?.text?.toString()?.trim().orEmpty()
            val duration=Regex("""(?:\d+:)?\d{1,3}:\d{2}""").find(value("duration"))?.value?:return@mapNotNull null
            val author=value("upuser")
            val name=title.text?.toString()?.trim().orEmpty()
            if(name.isBlank() || author.isBlank())return@mapNotNull null
            Video(name.take(140),author.take(50),duration)
        }
    }

    private fun Node.ready(window:Int)=isVisibleToUser && isEnabled && !isPassword &&
        windowId==window && packageName.toString()==target.pkg
    private fun Node.click(window:Int):Boolean{
        check(refresh() && ready(window) && isClickable && !isEditable)
        return performAction(Node.ACTION_CLICK)
    }
    override suspend fun observe():Observation{
        val screen=nav.read(target)
        val task=screen?.task?:nav.task(target)
        val tools=mutableListOf<Tool>()
        val anchors=mutableListOf<String>()
        val rows=mutableListOf<String>()
        fun view(facts:String,done:Evidence?=null)=Observation(
            Revision(nav.id,target.pkg,task,screen?.window,anchors,screen?.field()?.let(TextReplace::value),rows),facts,tools,done)
        if(screen==null){
            if(nav.canLaunch(target)){
                tools.add(Tool("OPEN","打开${profile.title}",Kind.LAUNCH){nav.launch(target,task)})
            }
            return view("目标未在副屏前台")
        }
        if(screen.nodes.isEmpty())return view("等待页面加载")
        nav.bind(target,screen.task)
        if(!stage.search)return view("目标可见",Evidence("已打开${profile.title}"))
        fun bind(n:Node,name:String,label:String,kind:Kind,fire:(Node)->Boolean){
            if(name !in catalog || !n.ready(screen.window))return
            val rect=Rect().also{n.getBoundsInScreen(it)}
            if(rect.isEmpty)return
            val handle=n.viewIdResourceName?:return
            anchors.add("$name/$handle/$rect")
            val warning=when{
                name=="SUBMIT"->profile.title+" · 检索「"+term+"」。可能留下搜索记录，无法自动撤销。"
                name=="TYPE"->profile.title+" · 填入「"+term+"」。可能触发搜索建议或覆盖已有内容，无法保证撤回。"
                else->null
            }
            tools.add(Tool(name,label,kind,warning){
                check(n.refresh() && n.ready(screen.window) && n.viewIdResourceName==handle &&
                    Rect().also{n.getBoundsInScreen(it)}==rect){"控件已变化"}
                collected.undo=null
                fire(n)
            })
        }
        if(list && term.isNotEmpty() && screen.results()){
            val recycler=screen.find("recycler_view")?:return view("等待搜索结果")
            if(screen.find("loading_view")!=null)return view("正在加载")
            val videos=screen.videos()
            rows.addAll(screen.markers())
            if(rows.isEmpty())return view("等待可识别的结果列表")
            collected.accept(videos)
            val more=recycler.isScrollable && recycler.parent?.key()=="result_container" &&
                Node.AccessibilityAction.ACTION_SCROLL_FORWARD in recycler.actionList
            val progress="已收集 ${collected.count}/${stage.limit}，已翻 ${collected.pages} 次"
            if(collected.count>=stage.limit || collected.pages>=7 || !more){
                return view(progress,Evidence(progress,collected.report(),collected.count<stage.limit))
            }
            bind(recycler,"SCROLL","$progress · 下翻",Kind.CLICK){
                it.performAction(Node.ACTION_SCROLL_FORWARD)
            }
            return view(progress)
        }
        if(collected.submitted && list && !screen.results()){
            throw YieldToUser("原结果页已离开，请核对后恢复")
        }
        val field=screen.field()
        if(field!=null){
            if(term.isEmpty())return view("搜索框可见",Evidence("搜索框可用"))
            if(collected.submitted && field.text?.toString()!=term)
                throw YieldToUser("关键词已变化，保留当前输入")
            if(TextReplace.value(field)!=term){
                val priorValue=TextReplace.value(field)
                bind(field,"TYPE",if(priorValue.isEmpty())"填写指定搜索词" else "替换已有搜索词",Kind.WRITE){
                    TextReplace.write(it,priorValue,term)
                }
                return view("搜索框可用，关键词未填写")
            }
            if(list){
                screen.find("action_search")?.let{n->
                    bind(n,"SUBMIT","提交视频搜索",Kind.CLICK){
                        check(field.refresh() && field.text.toString()==term)
                        it.click(screen.window)
                    }
                }
            }else{
                if(collected.submitted){
                    val msg=screen.messageResult()?:return view("等待匹配状态")
                    return view("已核验信息搜索",Evidence("已核对匹配状态",msg))
                }
                if(screen.find("zero_state_search_fragment")!=null && field.isFocused &&
                    Node.AccessibilityAction.ACTION_IME_ENTER in field.actionList){
                    bind(field,"SUBMIT","提交信息检索",Kind.CLICK){
                        check(it.text?.toString()==term && it.isFocused && it.isEditable)
                        it.performAction(Node.AccessibilityAction.ACTION_IME_ENTER.id)
                    }
                }
            }
            return view("关键词已逐字核验，待提交")
        }
        val entry=screen.find(profile.button)?:if(list)screen.find("search_fake_text") else null
        if(entry!=null && entry.isClickable && !entry.isEditable){
            bind(entry,"SEARCH","进入搜索页",Kind.CLICK){it.click(screen.window)}
        }
        return view("应用已打开，未进入搜索框")
    }

    override suspend fun verify(ticket:Ticket):String{
        val source=ticket.revision
        val before=when(source){
            is Revision -> source.also{check(it.display==nav.id && it.pkg==target.pkg)}
            is Receipt -> {
                check(source.scope==target.pkg && source.task==nav.task(target)){"原任务已失效，不重放"}
                Revision(nav.id,target.pkg,source.task,null,emptyList(),null,source.before)
            }
            else->error("不能核实原任务")
        }
        repeat(28){
            delay(240)
            val s=nav.read(target)?:return@repeat
            check(before.task==null || before.task==s.task){"核验时任务已更换"}
            val ok=when(ticket.name){
                "OPEN"->s.nodes.isNotEmpty()
                "SEARCH"->s.field()!=null
                "TYPE"->s.field()?.let(TextReplace::value)==term && (before.window==null || before.window==s.window)
                "SUBMIT"->if(list)s.results() else s.messageResult()!=null
                "SCROLL"->s.results() && moved(before.rows,s.markers())
                else->false
            }
            if(ok){
                if(ticket.name=="SCROLL"){
                    delay(280)
                    val settled=nav.read(target)?:return@repeat
                    if(settled.task!=s.task || !settled.results() || !moved(before.rows,settled.markers()))return@repeat
                }
                if(!list && ticket.name=="SUBMIT"){
                    delay(400)
                    if(nav.read(target)?.messageResult()!=s.messageResult())return@repeat
                }
                nav.bind(target,s.task)
                if(ticket.name=="TYPE" && source is Revision && source.window==s.window){
                    val original=source.value.orEmpty()
                    collected.undo=Operation(Kind.RESTORE,"恢复搜索框原输入",submit={
                        check(nav.authorize(profile.title+" · 将搜索框恢复到填写前，可能再次触发建议。已产生的搜索记录不会被删除。"))
                        val current=checkNotNull(nav.read(target))
                        check(current.task==s.task && current.window==s.window && !collected.submitted)
                        val field=checkNotNull(current.field())
                        check(field.refresh() && field.ready(s.window) && field.isEditable && field.text.toString()==term)
                        dispatch()
                        check(field.performAction(Node.ACTION_SET_TEXT,android.os.Bundle().apply{
                            putCharSequence(Node.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,original)
                        }))
                    },verify={
                        delay(380)
                        val after=checkNotNull(nav.read(target))
                        check(after.window==s.window && after.task==s.task &&
                            checkNotNull(after.field()).text?.toString().orEmpty()==original)
                    })
                }
                if(ticket.name=="SUBMIT")collected.submitted=true
                if(ticket.name=="SCROLL")collected.pages++
                return when(ticket.name){
                    "OPEN"->"目标可见"
                    "SEARCH"->"搜索框可用"
                    "TYPE"->"输入已匹配"
                    "SCROLL"->"结果列表已更新"
                    else->"检索已响应"
                }
            }
        }
        error("未核实操作结果，不重发")
    }
}
