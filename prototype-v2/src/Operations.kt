package demo

import kotlinx.coroutines.*

// Session state remains on the caller dispatcher. Only the HTTP transport switches to IO.
// A failed or cancelled read cannot release an action or leave a detached child.
internal suspend fun <A,B> parallelReads(first:suspend ()->A,second:suspend ()->B):Pair<A,B> = coroutineScope {
    val pending=async(start=CoroutineStart.UNDISPATCHED){first()}
    val other=second()
    pending.await() to other
}

enum class Kind { LAUNCH, PLAN, CLICK, WRITE, SAVE, CHECK, RESTORE }
enum class Phase { RUNNING, VERIFIED, FAILED, CANCELLED, UNKNOWN, PROPOSED, SKIPPED, OBSERVED }
data class Step(val kind:Kind,val label:String,val phase:Phase,val ms:Long=0)

// A node can submit at most once. Verification may poll, but must never resubmit.
class Submission(private val guard:()->Unit={}) {
    var sent=false
        private set
    suspend fun dispatch(){
        check(!sent)
        currentCoroutineContext().ensureActive()
        guard()
        currentCoroutineContext().ensureActive()
        sent=true
    }
}
class Operation<T>(
    val kind:Kind, val label:String,
    val submit:suspend Submission.()->T,
    val verify:suspend (T)->Unit,
    val reverse:((T)->Operation<Unit>?)?=null
)
class Steps(private val guard:()->Unit={},private val emit:(Step)->Unit){
    fun note(phase:Phase,label:String){
        require(phase in setOf(Phase.PROPOSED,Phase.SKIPPED,Phase.OBSERVED))
        emit(Step(Kind.CHECK,label,phase))
    }
    var undo:Operation<Unit>?=null
        private set
    suspend fun <T> perform(node:Operation<T>):T {
        currentCoroutineContext().ensureActive()
        val start=System.nanoTime()
        fun report(p:Phase)=emit(Step(node.kind,node.label,p,(System.nanoTime()-start)/1000000))
        report(Phase.RUNNING)
        if(node.kind !in setOf(Kind.CHECK,Kind.PLAN))undo=null
        val submission=Submission(guard)
        try{
            currentCoroutineContext().ensureActive()
            guard()
            val result=node.submit(submission)
            currentCoroutineContext().ensureActive()
            node.verify(result)
            currentCoroutineContext().ensureActive()
            undo=node.reverse?.invoke(result)?:undo
            report(Phase.VERIFIED)
            return result
        }catch(e:CancellationException){report(if(submission.sent)Phase.UNKNOWN else Phase.CANCELLED);throw e}
        catch(e:Exception){report(if(submission.sent)Phase.UNKNOWN else Phase.FAILED);throw e}
    }
}

