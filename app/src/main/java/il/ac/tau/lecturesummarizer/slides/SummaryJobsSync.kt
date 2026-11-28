package il.ac.tau.lecturesummarizer.slides

import androidx.work.WorkInfo
import androidx.work.WorkManager
import il.ac.tau.lecturesummarizer.LectureApp
import il.ac.tau.lecturesummarizer.data.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Read-only reconciliation, coalesced across header, Home and course-list observers. */
object SummaryJobsSync {
 private val locks=mutableMapOf<String,Mutex>();private val checked=java.util.concurrent.ConcurrentHashMap<String,Long>()
 suspend fun refresh(app:LectureApp,l:Lecture)=withContext(Dispatchers.IO){
  val remote=l.remoteId ?: return@withContext
  val lock=synchronized(locks){locks.getOrPut(l.id){Mutex()}}
  lock.withLock {
   val now=System.currentTimeMillis();if(now-(checked[l.id]?:0)<15000)return@withLock
   checked[l.id]=now
   val api=ApiProvider.get(app.settings)
   try{
    val remoteStates=api.summaryJobStates(remote)
    val store=SummaryVariantState(app)
    clearDeadLocalPending(app,store,l.id,remoteStates)
    reconcile(store,l.id,remoteStates)
    // If a locally FAILED lecture already finished on the server (e.g. via mini-PC cron), pull its PDF and flip to Ready.
    if(l.state==LectureState.FAILED && !il.ac.tau.lecturesummarizer.upload.JobAutoRecovery.isDenied(l.error)){
     val readyJob=listOf("detailed","standard","compact").firstNotNullOfOrNull{d->remoteStates[d]?.takeIf{it.state=="ready"}?.jobId}
      ?: remoteStates.values.firstOrNull{it.state=="ready"}?.jobId
     if(readyJob!=null){
      il.ac.tau.lecturesummarizer.upload.JobAutoRecovery(app).clear(l.id)
      il.ac.tau.lecturesummarizer.upload.JobAutoRecoveryWorker.cancelLecture(app,l.id)
      app.repo.updateLecture(l.id){it.copy(jobId=readyJob,state=LectureState.PROCESSING,error=null,stage="done",progress=99)}
      il.ac.tau.lecturesummarizer.upload.JobPollWorker.enqueue(app,l.id,replace=true)
     }
    }
    // Chips alone don't advance orphaned derive jobs — kick them if nothing local is polling.
    val orphans=remoteStates.filter{(_,s)->s.state=="updating"&&s.jobId.isNotBlank()}
     .filter{(d,_)->
      val local=SummaryVariantState(app).entry(l.id,d)
      // Adopt orphans even under legacy synthetic pending tokens that block regenerate.
      local==null||local.token.startsWith("server:")||local.token=="legacy"||local.state=="error"||!local.pending
     }
     .mapValues{it.value.jobId}
    if(orphans.isNotEmpty()){
     runCatching{api.advanceAllJobs(remote)}
     SummaryRefreshWorker.adopt(app,l.id,orphans)
    }
   }
   catch(e:CancellationException){throw e}catch(_:Exception){/* Network errors never masquerade as Done or overwrite an active worker. */}
  }
 }
 /**
  * Clear stale local queued/updating/error markers left behind by dead/finished workers when WorkManager
  * has no active work for that density and the server does not report that state.
  */
 private fun clearDeadLocalPending(app:LectureApp,store:SummaryVariantState,id:String,remote:Map<String,SummaryJobState>){
  val stale=store.entries(id).filterValues{it.pending || it.state=="error"}
  if(stale.isEmpty())return
  val wm=runCatching{WorkManager.getInstance(app)}.getOrNull() ?: return
  fun hasLiveWork(name:String):Boolean=runCatching{
   wm.getWorkInfosForUniqueWork(name).get().any{it.state==WorkInfo.State.RUNNING||it.state==WorkInfo.State.ENQUEUED}
  }.getOrDefault(true)
  val sharedLive=hasLiveWork("summary-material-refresh-$id")
  stale.forEach{(density,entry)->
   val remoteState=remote[density]?.state
   if(entry.pending && remoteState=="updating")return@forEach
   if(entry.state=="error" && remoteState=="error")return@forEach
   if(!sharedLive && !hasLiveWork("summary-density-$id-$density")){
    store.clear(id,density)
   }
  }
 }
 fun reconcile(store:SummaryVariantState,id:String,remote:Map<String,SummaryJobState>){
  remote.forEach{(density,job)->
   val local=store.entry(id,density)
   if(local?.pending==true&&!local.token.startsWith("server:"))return@forEach // Locally queued work may not have reached the server yet.
   val token="server:${job.jobId}"
   if(local?.token!=token)store.claim(id,listOf(density),token)
   store.update(id,density,token,job.state,if(job.state=="ready")100 else 0,job.stage)
  }
 }
}
