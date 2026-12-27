package demo

// Impact and evidence are independent. A page transition is never a business result.
internal enum class ReviewDepth { NAVIGATION, EDIT, VERIFY }
internal object ExecutionPolicy {
    // A system key never authorizes a dialog button or any subsequent click.
    fun needsApproval(op:String,automatic:Boolean,forced:Boolean)=
        !automatic && op!="BACK" && (forced || op !in setOf("DOWN","UP"))

    fun depth(intent:String,sensitive:Boolean,explicitReview:Boolean):ReviewDepth=when{
        sensitive || explicitReview->ReviewDepth.VERIFY
        intent=="NAV"->ReviewDepth.NAVIGATION
        intent=="EDIT"->ReviewDepth.EDIT
        else->ReviewDepth.VERIFY
    }
    // Explicit detail visits are stronger than a request for names. A search
    // card can prove a query but cannot also prove visits to the results.
    fun needsVisit(source:String,c:Criterion)=!c.newOnly && !c.all &&
        ("详情" in c.description || "详情" in source && c.count>1)
    // Match only an explicit "open <page>, read <field>" request. Do not
    // infer an extra step from a page name or a model-suggested route.
    private val pageRequest=Regex("""(?:进入|点开|打开)[“「]?([^，。；,;”」\n]{2,16})[”」]?[，,]\s*(?:分别)?(?:查看|读取|记下|查阅)([^。；;\n]{2,80})""")
    fun requiredPage(source:String,c:Criterion):String?{
        if(c.newOnly || c.all)return null
        val field=c.description.substringBefore('（').substringBefore('(').trim()
            .removeSuffix("当前值").removeSuffix("的").removePrefix("查看").removePrefix("读取")
        if(field.length<2)return null
        return pageRequest.findAll(source).firstOrNull{m->
            val asked=m.groupValues[2].substringBefore("，").substringBefore(",").removePrefix("当前")
            field in asked || asked.length>=3 && asked in field || m.groupValues[1] in field
        }?.groupValues?.get(1)?.trim()
    }
    fun opened(page:String,h:Hop?)=h!=null && h.op in setOf("CLICK","POINT") &&
        (h.from!=h.to || h.leftWindow) && (page in h.target || page in h.action)
    fun boundTitle(subject:String,h:Hop):Boolean{
        val title=subject.filter(Char::isLetterOrDigit)
        if(title.length<2)return false
        return listOf(h.target,h.action.removePrefix("点击")).map{it.filter(Char::isLetterOrDigit)}
            .any{title in it || it.length>=6 && title.startsWith(it)}
    }
    fun eligibleReads(source:String,board:ProgressBoard,hits:List<Finding>,last:Hop?):List<Finding>{
        var visited=false
        return hits.filter{f->
            val c=board.state.checks.getOrNull(f.index)?:return@filter false
            if(f.index !in board.missing || f.added || f.boundary.isNotBlank())return@filter false
            if(Regex("^(?:最后|再|然后|最终|之后)?(?:返回|回到|退回)").containsMatchIn(c.description)){
                return@filter board.missing.none{it<f.index} && last!=null &&
                    last.op in setOf("BACK","CLICK","POINT") && (last.leftWindow || last.from!=last.to)
            }
            val required=requiredPage(source,c)
            if(required!=null && !opened(required,last))return@filter false
            if(!needsVisit(source,c))return@filter true
            if(visited || last==null || last.op !in setOf("CLICK","POINT") ||
                last.from==last.to && !last.leftWindow || f.subject.length<2)return@filter false
            val bound=boundTitle(f.subject,last)
            if(bound)visited=true
            bound
        }
    }
    fun progressHint(board:ProgressBoard):String{
        val missing=board.missing.filter{board.state.checks[it].all || board.remaining(it)>0}
        if(missing.isEmpty())return "分项已齐，申请 DONE 总体验收，勿重做。"
        return buildString{
            append("仅推进尚缺的目标 ")
            append(missing.joinToString{board.state.checks[it].line(it)})
            if(board.state.results.isNotEmpty())append("。已证实的对象不再操作；对象上的状态或反向按钮不是导航入口。")
            if(missing.any{board.state.checks[it].all})
                append("。核对集合归属，不能用其他对象的列表代替。滚动前采集同一视区的条目和边界。")
            append(" 若下一目标属于别处且当前无合适入口，考虑通过 BACK 逐层返回已知入口，不要猜测隐藏控件。")
        }
    }
    fun linked(owner:String,proof:String,goal:String,criterion:String,hop:Hop,added:Boolean):Boolean{
        if(owner.isBlank() || proof.isBlank() || owner==proof || owner !in goal && owner !in criterion && owner !in hop.target)return false
        if(!added)return true
        return hop.disappeared.isNotEmpty() && proof in hop.appeared && proof !in hop.disappeared &&
            (owner in hop.target || owner in hop.intent || owner in hop.before)
    }
}