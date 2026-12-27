package demo

// Local veto in addition to model risk reporting. No page text can grant permission.
internal object Approval {
    private val protected=Regex("支付|购买|下单|转账|充值|登录|注册|验证码|授权|密码|提现|开通|投币|赌|博彩|烟草|酒类")
    private val standard=Regex(protected.pattern+"|发送|删除")
    fun denied(t:Target)=if(t.messages)protected else standard
    private val secret=Regex("""验证码|校验码|动态码|一次性密码|登录码|安全码|口令|\b(?:otp|passcode|verification code|security code|one.time (?:code|password))\b""",RegexOption.IGNORE_CASE)
    fun credential(text:String)=secret.containsMatchIn(text)
    private val outgoing=Regex("""发送|发出|回复|转发|删除|移除|清空|撤回|拨打|呼叫|确认|确定|提交|send|reply|forward|delete|remove|confirm|call""",RegexOption.IGNORE_CASE)
    fun messageReview(t:Target,op:String,unknown:Boolean,vararg labels:String)=t.messages &&
        (op=="POINT" || op=="CLICK" && (unknown || labels.any{outgoing.containsMatchIn(it)}))
    private val funds=Regex("""资金|金额|支付|付款|扣款|转[账帐]|收款|汇款|红包|打赏|投币|下单|结算|交易|购买|付费|续费|充值|提现|开通会员|充值卡|免密|钱包|银行卡|余额|退款|借款|分期|贷款|理财|捐赠|捐款|订单|收银台|订购|订阅费|免费试用|自动续|押金|预付|费用|[￥¥$€£₹]|\d+(?:\.\d+)?\s*(?:元|块钱|人民币|美元|港币)|\b(?:buy|pay|payment|checkout|purchase|billing|subscribe|refund|transfer|donate|CNY|RMB|USD)\b""",RegexOption.IGNORE_CASE)
    fun monetary(vararg evidence:String)=evidence.any{funds.containsMatchIn(it)}

}
