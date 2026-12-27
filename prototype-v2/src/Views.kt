package demo

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.*
import android.widget.*

class Console:Activity(){
    lateinit var status:TextView
    lateinit var goal:EditText
    lateinit var start:Button
    lateinit var pause:Button
    lateinit var stop:Button
    lateinit var controls:LinearLayout
    lateinit var undo:Button
    lateinit var live:TextView
    lateinit var auto:Switch
    private lateinit var responses:LinearLayout
    internal fun choices(labels:List<String>,pick:(Int)->Unit){
        responses.removeAllViews()
        responses.visibility=if(labels.isEmpty())View.GONE else View.VISIBLE
        labels.forEachIndexed{i,label->
            responses.action(label,pale,teal){
                if(responses.isShown)pick(i)
            }.apply{
                textSize=14f;filterTouchesWhenObscured=true
                layoutParams=LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(4)}
                minimumHeight=dp(40);pad(8)
            }
        }
    }
    lateinit var composer:LinearLayout
    var control:(String)->Unit={}
    var background:(Boolean)->Unit={}
    private lateinit var scroll:ScrollView
    private lateinit var chat:LinearLayout
    private lateinit var history:LinearLayout
    private lateinit var heading:TextView
    private lateinit var report:TextView
    private val rows=mutableListOf<TextView>()
    private fun bottom(){scroll.post{scroll.scrollTo(0,chat.height)}}
    private fun disclosure(){
        val executed=rows.count{it.text.startsWith("已执行  ")}
        val summary=if(executed==0)"执行记录" else "已执行 $executed 次操作"
        heading.text=(if(history.visibility==View.VISIBLE)"▾  " else "▸  ")+summary+"  ·  "+rows.size+" 条记录"
    }
    fun turn(input:String,events:List<String> = emptyList(),answer:String=""){
        goal.setText("")
        rows.clear()
        chat.space(18)
        chat.txt(input,16,white).apply{
            background=shape(ink,17);pad(14)
            setOnClickListener{if(goal.isEnabled){goal.setText(input);goal.setSelection(input.length)}}
            layoutParams=LinearLayout.LayoutParams(-2,-2).apply{gravity=Gravity.END;marginStart=dp(32)}
        }
        chat.space(12)
        val card=chat.card(white,14)
        heading=card.txt("",14,teal,true)
        heading.setPadding(0,dp(6),0,dp(8))
        history=LinearLayout(this).apply{orientation=1}
        card.addView(history,-1,-2)
        for(e in events)rows.add(history.txt(e,13,muted).apply{setPadding(0,dp(4),0,dp(4))})
        val block=history
        val title=heading
        title.setOnClickListener{
            block.visibility=if(block.visibility==View.VISIBLE)View.GONE else View.VISIBLE
            title.text=(if(block.visibility==View.VISIBLE)"▾" else "▸")+title.text.drop(1).toString()
        }
        report=card.txt("",16,ink).apply{setLineSpacing(3f,1.1f);setTextIsSelectable(true);setPadding(0,dp(8),0,0)}
        disclosure()
        results(emptyList())
        if(answer.isNotEmpty())complete(answer)
        bottom()
    }
    fun complete(answer:String):List<String>{
        history.visibility=View.GONE;disclosure()
        results(listOf(answer))
        return rows.map{it.text.toString()}
    }
    fun results(items:List<String>){
        report.text=items.joinToString("\n\n")
        report.visibility=if(items.isEmpty())View.GONE else View.VISIBLE
        bottom()
    }
    fun interruptStep(){
        rows.lastOrNull()?.let{if(it.text.startsWith("…"))it.text="Ⅱ  "+it.text.drop(1)}
    }
    fun step(s:Step){
        val row=if(s.phase in setOf(Phase.RUNNING,Phase.PROPOSED,Phase.SKIPPED,Phase.OBSERVED) || rows.isEmpty()){
            history.txt("",13,ink).also{rows.add(it);it.setPadding(0,dp(5),0,dp(5))}
        }else rows.last()
        val prefix=when(s.phase){
            Phase.VERIFIED->if(s.kind==Kind.CLICK || s.kind==Kind.WRITE)"已执行" else "✓"
            Phase.PROPOSED->"拟执行"
            Phase.SKIPPED->"未执行"
            Phase.OBSERVED->"回读"
            Phase.RUNNING->"…"
            Phase.CANCELLED->"Ⅱ"
            Phase.UNKNOWN->"?  结果待确认"
            else->"!"
        }
        row.text="$prefix  "+s.label+if(s.phase==Phase.VERIFIED && s.ms>=1000)"  ·  "+(s.ms/1000)+" 秒" else ""
        disclosure();bottom()
        row.setTextColor(if(s.phase==Phase.VERIFIED)teal else ink)
    }
    override fun onCreate(b:Bundle?){
        super.onCreate(b)
        window.decorView.post { window.insetsController?.setSystemBarsAppearance(8,8) }
        val body=LinearLayout(this).apply{orientation=1;setBackgroundColor(paper)}
        setContentView(body)
        body.setOnApplyWindowInsetsListener { _,i->
            val inset=i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
            body.setPadding(dp(16),inset.top+dp(10),dp(16),inset.bottom+dp(10));i
        }
        body.line().apply{
            addView(Mark(context),dp(32),dp(32))
            txt("  PhoneUse V2",20,ink,true)
            space(8)
            live=txt("○  连接中",12,teal,true).weight().apply{maxLines=1}
            auto=Switch(context).apply{
                text="自动授权"
                contentDescription="自动授权已有能力，包括页面发送给模型和任务内操作。关闭将暂停执行。"
                textSize=14f;setTextColor(ink);switchPadding=dp(6)
                trackTintList=android.content.res.ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked),intArrayOf()),intArrayOf(teal,0xffb5c5cb.toInt()))
                thumbTintList=android.content.res.ColorStateList.valueOf(white)
                isChecked=false;isEnabled=false;isSaveEnabled=false
                filterTouchesWhenObscured=true
                setOnCheckedChangeListener{_,enabled->control(if(enabled)"autoOn" else "autoOff")}
            }
            addView(auto,-2,dp(44))
        }
        body.space(4)
        scroll=ScrollView(this)
        chat=LinearLayout(this).apply{orientation=1}
        scroll.addView(chat)
        body.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        chat.space(14)
        chat.card(white,15).txt("想让我在手机上做什么？",17,ink,true)
        status=body.txt("等待副屏连接，请从 V2 启动脚本 启动",13,muted).apply{pad(8)}
        responses=LinearLayout(this).apply{orientation=1;visibility=View.GONE}
        body.addView(responses,-1,-2)
        undo=body.action("恢复搜索框原输入",pale,teal){control("undo")}.apply{visibility=View.GONE}
        controls=body.line().apply{
            visibility=View.GONE
            pause=action("暂停",ink,mint){control("pause")}.weight()
            space(10)
            stop=action("结束任务",white,0xffa33830.toInt()){control("stop")}.weight()
        }
        composer=body.line().apply{background=shape(white,20);pad(7)}
        goal=EditText(this).apply{
            setTextColor(ink);textSize=16f;hint="输入任务…";setHintTextColor(muted)
            maxLines=4;background=null;pad(9);isEnabled=false
        }
        composer.addView(goal,LinearLayout.LayoutParams(0,-2,1f))
        start=composer.action("发送",ink,mint){
            window.insetsController?.hide(WindowInsets.Type.ime())
            goal.clearFocus();control("run")
        }.apply{isEnabled=false;layoutParams.width=dp(62)}
        onBackInvokedDispatcher.registerOnBackInvokedCallback(0){moveTaskToBack(true)}
    }
    override fun onStart(){super.onStart();background(false)}
    override fun onStop(){background(true);super.onStop()}
    override fun onDestroy(){control("exit");super.onDestroy()}
}
