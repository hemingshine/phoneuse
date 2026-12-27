package demo

import android.app.*
import android.content.*
import android.graphics.PixelFormat
import android.view.*
import android.widget.*
import kotlin.math.abs

class Monitor(private val app:Context,private val command:(String)->Unit){
    private val wm=app.getSystemService(WindowManager::class.java)
    private val nm=app.getSystemService(NotificationManager::class.java)
    private val keyguard=app.getSystemService(KeyguardManager::class.java)
    private val params=WindowManager.LayoutParams(app.dp(164),-2,WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_SECURE,PixelFormat.TRANSLUCENT)
    private val box=LinearLayout(app).apply{orientation=1;pad(6);background=shape(ink,17)}
    private val header=box.line()
    private val title=header.txt("●  副屏",13,mint,true).weight()
    private val toggle=header.action("收起",ink,white){command("hide")}
    val image=ImageView(app)
    val progress=box.txt("等待任务",12,white).apply{maxLines=3}
    private val pause:Button
    private val stop:Button
    private val handoff:Button
    val shown get()=box.isAttachedToWindow
    private val receiver=object:BroadcastReceiver(){
        override fun onReceive(c:Context,i:Intent){
            when(i.action){
                Intent.ACTION_SCREEN_OFF->command("lock")
                "demo.STOP"->command("stopNotice")
            }
        }
    }
    init{
        box.addView(image,-1,app.dp(246))
        val buttons=box.line()
        buttons.action("返回",ink,white){command("console")}.weight()
        pause=buttons.action("暂停",ink,mint){command("pauseOverlay")}.weight()
        stop=buttons.action("停止",ink,0xffffa8a0.toInt()){command("stopOverlay")}.weight()
        handoff=box.action("移到主屏并停止",mint,ink){command("handoff")}.apply{
            filterTouchesWhenObscured=true
        }
        params.gravity=Gravity.TOP or Gravity.LEFT
        params.x=wm.currentWindowMetrics.bounds.width()-params.width-app.dp(10)
        params.y=app.dp(74)
        var x=0;var y=0;var sx=0f;var sy=0f
        title.setOnTouchListener{_,e->
            when(e.actionMasked){
                0->{x=params.x;y=params.y;sx=e.rawX;sy=e.rawY}
                2->{
                    val bounds=wm.currentWindowMetrics.bounds
                    params.x=(x+e.rawX-sx).toInt().coerceIn(0,maxOf(0,bounds.width()-box.width))
                    params.y=(y+e.rawY-sy).toInt().coerceIn(0,maxOf(0,bounds.height()-box.height-app.dp(60)))
                    wm.updateViewLayout(box,params)
                }
            }
            true
        }
        app.registerReceiver(receiver,IntentFilter("demo.STOP").apply{addAction(Intent.ACTION_SCREEN_OFF)},Context.RECEIVER_NOT_EXPORTED)
        nm.createNotificationChannel(NotificationChannel("session","副屏任务",NotificationManager.IMPORTANCE_LOW))
    }
    internal fun offlineHandoff(){check(handoff.performClick())}
    fun notifyStop(){
        val intent=PendingIntent.getBroadcast(app,0,Intent("demo.STOP").setPackage(app.packageName),PendingIntent.FLAG_IMMUTABLE)
        val open=PendingIntent.getActivity(app,1,Intent(app,Console::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),PendingIntent.FLAG_IMMUTABLE)
        nm.notify(71,Notification.Builder(app,"session").setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("PhoneUse V2 · 副屏执行中").setContentText("点此查看任务进度").setOngoing(true)
            .setContentIntent(open).addAction(Notification.Action.Builder(null as android.graphics.drawable.Icon?,"停止任务",intent).build()).build())
    }
    suspend fun awaitNotice(){
        repeat(20){
            if(nm.activeNotifications.any{it.id==71})return
            kotlinx.coroutines.delay(50)
        }
        guard()
    }
    fun guard(){
        check(!keyguard.isDeviceLocked){"请先解锁"}
        check(nm.areNotificationsEnabled() && nm.getNotificationChannel("session").importance>0 &&
            nm.activeNotifications.any{it.id==71}){"请开启任务通知"}
    }
    fun show(){
        if(!shown && android.provider.Settings.canDrawOverlays(app))try{wm.addView(box,params)}
        catch(e:WindowManager.BadTokenException){android.util.Log.w("PhoneUse","浮窗不可用",e)}
        catch(e:SecurityException){android.util.Log.w("PhoneUse","浮窗授权变化",e)}
    }
    fun detach(){if(shown)wm.removeViewImmediate(box);image.setImageDrawable(null)}
    fun state(running:Boolean,paused:Boolean,hidden:Boolean){
        toggle.text=if(hidden)"展开" else "收起"
        progress.visibility=if(hidden)View.GONE else View.VISIBLE
        image.visibility=if(hidden)View.GONE else View.VISIBLE
        title.text=if(paused)"Ⅱ  暂停" else if(running)"●  执行中" else "●  副屏"
        pause.isEnabled=running;pause.text=if(paused)"继续" else "暂停"
        stop.isEnabled=running
        handoff.isEnabled=running
        handoff.visibility=if(hidden)View.GONE else View.VISIBLE
        pause.alpha=if(running)1f else .4f
        stop.alpha=pause.alpha
        if(!running)nm.cancel(71)
    }
    private var question:View?=null
    fun dismissQuestion(){
        question?.let{if(it.isAttachedToWindow)wm.removeViewImmediate(it)}
        question=null
    }
    fun ask(name:String,move:Boolean=false,warning:String?=null,preview:android.graphics.Bitmap?=null,option:PreviewOption?=null):Boolean{
        if(!android.provider.Settings.canDrawOverlays(app))return false
        dismissQuestion()
        val card=LinearLayout(app).apply{
            orientation=1;pad(16);background=shape(ink,18)
            txt(if(warning!=null)"允许本次操作？" else if(move)"将${name}移到副屏？" else "正在使用$name，暂停任务吗？",17,white,true)
            space(8)
            if(option!=null){
                line().apply{
                    addView(ImageView(app).apply{setImageBitmap(preview)},LinearLayout.LayoutParams(0,app.dp(128),2f))
                    addView(ImageView(app).apply{setImageBitmap(option.screen)},LinearLayout.LayoutParams(0,app.dp(128),1f))
                }
                addView(CheckBox(app).apply{
                    text="同时发送右侧整屏给 DeepSeek 预读下一步（可选，可能多一次调用）"
                    textSize=13f;setTextColor(white)
                    buttonTintList=android.content.res.ColorStateList.valueOf(mint)
                    isChecked=false
                    setOnCheckedChangeListener{_,enabled->option.selected=enabled}
                },-1,-2)
            }else if(preview!=null)addView(ImageView(app).apply{setImageBitmap(preview)},-1,app.dp(145))
            val detail=txt(warning ?: if(move)"主屏后台仍保留这个应用。允许移动后，当前页面会出现在副屏预览中。" else "已拦住下一步。选择等待后，离开应用时会重新核验副屏。",13,white)
            removeView(detail)
            val scroll=ScrollView(app).apply{addView(detail)}
            addView(scroll,-1,-2)
            scroll.viewTreeObserver.addOnGlobalLayoutListener{
                val max=wm.currentWindowMetrics.bounds.height()/3
                if(scroll.height>max)scroll.layoutParams=scroll.layoutParams.apply{height=max}
            }
            space(12)
            line().apply{
                action(if(warning!=null)"仅允许一次" else if(move)"移到副屏" else "暂停任务",mint,ink){command(if(move)"moveYes" else "acceptPause")}.weight()
                space(6)
                action(if(warning!=null)"暂不允许" else if(move)"保留原处" else "离开后继续",white,ink){command(if(move)"moveNo" else "waitAway")}.weight()
            }
            action("移到主屏并停止",ink,mint){command("handoff")}
            action("停止任务",ink,white){command("stopPrompt")}
        }
        val lp=WindowManager.LayoutParams(app.dp(332),-2,WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_SECURE,
            PixelFormat.TRANSLUCENT).apply{gravity=Gravity.CENTER}
        return try{card.filterTouchesWhenObscured=true;wm.addView(card,lp);question=card;true}
        catch(e:RuntimeException){false}
    }
    fun close(){dismissQuestion();detach();nm.cancel(71);app.unregisterReceiver(receiver)}
}

