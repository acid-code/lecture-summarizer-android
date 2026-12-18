package il.ac.tau.lecturesummarizer.study
import android.app.Application
import il.ac.tau.lecturesummarizer.data.*
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import okhttp3.mockwebserver.*
import java.util.concurrent.CopyOnWriteArrayList
import org.json.JSONObject
@RunWith(RobolectricTestRunner::class) @Config(application=Application::class,sdk=[34])
class StudyHttpTest {
 @Test fun tutorSendsOnlyQuestionLanguageAndDeviceHeaders()=runBlocking{
   val records=CopyOnWriteArrayList<RecordedRequest>();val server=MockWebServer()
   server.dispatcher=object:Dispatcher(){override fun dispatch(request:RecordedRequest):MockResponse{if(request.path!!.endsWith("/tutor"))records+=request;return MockResponse().setBody(if(request.path!!.endsWith("/claim"))"{}"else TutorReply("answer","Lecture content",listOf(TutorCitation("t:0","transcript","Transcript","A supported sentence in the lecture."))).toJson().toString())}}
   server.start();try{val base=server.url("/").toString().removeSuffix("/");HttpLectureApi(base,"fixture-token","device-study-A").tutor("lecture-A","enzyme?","en");HttpLectureApi(base,"fixture-token","device-study-B").tutor("lecture-B","מה זה?","he",listOf("מהו אנזים?"));assertEquals(listOf("device-study-A","device-study-B"),records.map{it.getHeader("X-Device-Id")});assertTrue(records.all{it.getHeader("Authorization")=="Bearer fixture-token"});assertEquals(setOf("question","language"),JSONObject(records[0].body.readUtf8()).keys().asSequence().toSet());assertEquals(setOf("question","language","previous_questions"),JSONObject(records[1].body.readUtf8()).keys().asSequence().toSet())}finally{server.shutdown()}
 }
 @Test fun summaryGlossaryParsesAndRateRetryAfterIsPreserved()=runBlocking{
   val server=MockWebServer();server.dispatcher=object:Dispatcher(){override fun dispatch(request:RecordedRequest):MockResponse{
     val path=request.path!!;return when{path.endsWith("/claim")->MockResponse().setBody("{}");path.contains("summary.json")->MockResponse().setBody("""{"summary":{"glossary":[{"term":"Term","explanation":"Source definition"}]}}""");else->MockResponse().setResponseCode(429).addHeader("Retry-After","120").setBody("""{"error":"rate_limited"}""")}
   }}
   server.start();try{val api=HttpLectureApi(server.url("/").toString().removeSuffix("/"),"fixture-token","device-study-C");assertEquals(listOf(Concept("Term","Source definition")),api.glossary("lecture","standard"));try{api.tutor("lecture","Q","en");fail()}catch(e:HttpStatusException){assertEquals(429,e.code);assertEquals(120,e.retryAfterSeconds)}}finally{server.shutdown()}
 }
 @Test fun summaryExplainersKeepLectureTimeAndChapterLink()=runBlocking{
   val server=MockWebServer();server.dispatcher=object:Dispatcher(){override fun dispatch(request:RecordedRequest)=when{
     request.path!!.endsWith("/claim")->MockResponse().setBody("{}")
     request.path!!.contains("summary.json")->MockResponse().setBody("""{"summary":{"explainers":[{"term":"lac operon","lectureSec":760,"videoId":"lacoper1","title":"Lac operon explained","channel":"Khan Academy","startSec":252,"url":"https://www.youtube.com/watch?v=lacoper1&t=252s"},{"term":"nope","title":"x","url":"https://evil.example/watch"}]}}""")
     else->MockResponse().setResponseCode(404)
   }}
   server.start();try{
     val clips=HttpLectureApi(server.url("/").toString().removeSuffix("/"),"fixture-token","device-study-D").explainers("lecture","detailed")
     assertEquals(1,clips.size);assertEquals("lac operon",clips[0].term);assertEquals(760,clips[0].lectureSec);assertEquals(252,clips[0].startSec)
     assertEquals("12:40",lectureClock(760))
   }finally{server.shutdown()}
 }
 @Test fun courseGuideKeepsYoutubeStepsAndDropsOtherHosts()=runBlocking{
   val server=MockWebServer();server.dispatcher=object:Dispatcher(){override fun dispatch(request:RecordedRequest)=when{
     request.path!!.endsWith("/claim")->MockResponse().setBody("{}")
     request.path!!.endsWith("/guide")->MockResponse().setBody("""{"ready":true,"stale":false,"clips_incomplete":false,"steps":[{"n":1,"subject":"Neuron","lecture_id":"l1","lecture_title":"Lecture — 14/12","kind":"lecture","lecture_sec":191,"video":{"title":"10-Minute Neuroscience: Neurons","channel":"Neuroscientifically Challenged","url":"https://www.youtube.com/watch?v=neuronvid&t=77s","start_sec":77}},{"n":2,"subject":"Skip","lecture_id":"l1","lecture_title":"Lecture — 14/12","kind":"lecture","lecture_sec":10,"video":{"title":"Nope","channel":"x","url":"https://evil.example/watch","start_sec":0}}]}""")
     else->MockResponse().setResponseCode(404)
   }}
   server.start();try{
     val guide=HttpLectureApi(server.url("/").toString().removeSuffix("/"),"fixture-token","device-study-E").buildGuide("course")
     assertEquals(2,guide.steps.size);assertEquals("Neuron",guide.steps[0].subject);assertEquals(191,guide.steps[0].lectureSec);assertEquals(77,guide.steps[0].video!!.startSec)
     assertEquals("Skip",guide.steps[1].subject);assertEquals(null,guide.steps[1].video)
   }finally{server.shutdown()}
 }
}
