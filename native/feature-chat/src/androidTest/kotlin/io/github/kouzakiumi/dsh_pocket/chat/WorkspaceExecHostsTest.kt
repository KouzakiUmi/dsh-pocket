package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.json.*
import kotlin.test.assertEquals
import kotlin.time.Duration
import org.junit.Before
import org.junit.Rule
import org.junit.Test

class WorkspaceExecHostsTest {
 @get:Rule val rule=createComposeRule()
 private val en=L10n.of(L10nLocale.En); private val picked=mutableListOf<String>(); private val opened=mutableListOf<Triple<String,String,JsonObject>>()
 private class Fake(val owner:WorkspaceExecHostsTest,val allowed:Boolean=true,val gate:CompletableDeferred<Unit>?=null,val connectError:Boolean=false,val listError:Boolean=false,val createError:Boolean=false,var watchErrorOnce:Boolean=false):DshCarrier {
  override val kind="test"; val calls=mutableListOf<Pair<String,JsonObject>>(); var listCount=0; var attempts=0; var watchCount=0
  override fun allowsEndpoint(e:String)=if(e.startsWith("execHostOption/")) allowed else true
  override suspend fun openLink(options:DshMuxOptions)=Link(this)
  override suspend fun call(e:String,a:JsonObject,timeout:Duration?):DshRpcResult { calls+=e to a; if(e.endsWith("listDirectories")){listCount++;attempts++;if(listError&&attempts==1)return DshRpcResult.Error(DshRemoteException("x","bad"));return DshRpcResult.Ok(buildJsonObject{put("path",a["path"]?.jsonPrimitive?.content?:"/remote");put("root","/");put("home","/remote");putJsonArray("crumbs"){};putJsonArray("directories"){add(buildJsonObject{put("name","project");put("path","/remote/project")})}})};if(e.endsWith("createWorkspace"))return if(createError)DshRpcResult.Error(DshRemoteException("x","bad")) else DshRpcResult.Ok(buildJsonObject{put("path","/stand-in/project")});return DshRpcResult.Ok(JsonObject(emptyMap())) }
  inner class Link(val f:Fake):DshMuxLink {var cb:DshMuxFrameHandler?=null;override fun start(h:DshMuxFrameHandler,l:DshMuxLossHandler){cb=h};override fun open(id:String,e:String,p:JsonObject){owner.opened+=Triple(e,id,p);if(e.endsWith("watchHosts")){f.watchCount++;if(f.watchErrorOnce){f.watchErrorOnce=false;cb?.invoke(buildJsonObject{put("streamId",id);put("type","error");putJsonObject("error"){put("code","x");put("message","watch-bad")}})}else{item(id,buildJsonObject{putJsonArray("hosts"){add(buildJsonObject{put("handle","ssh:work");put("displayName","Work")})}});end(id)}}else if(e.endsWith("connect")){if(f.connectError)cb?.invoke(buildJsonObject{put("streamId",id);put("type","error");putJsonObject("error"){put("code","x");put("message","no")}})else{item(id,buildJsonObject{put("kind","stage");put("stage","authenticating")});if(f.gate==null)end(id)else f.gate.invokeOnCompletion{end(id)}}}};private fun item(id:String,v:JsonObject){cb?.invoke(buildJsonObject{put("streamId",id);put("type","item");put("value",v)})};private fun end(id:String){cb?.invoke(buildJsonObject{put("streamId",id);put("type","end")})};override fun sendItem(s:String,v:JsonElement?){};override fun endUplink(s:String){};override fun cancel(s:String){};override suspend fun close(c:Int,r:String){}}
 }
 private lateinit var carrier:Fake
 @Before fun reset(){picked.clear();opened.clear()}
 private fun show(c: Fake = Fake(this)) {
  carrier = c
  rule.setContent {
   DshTheme(darkTheme = false) {
    val visible = remember { mutableStateOf(true) }
    if (visible.value) WorkspaceFolderPicker(c, en, { visible.value = false },
     { picked += it; null }, {}, locationsFirst = true)
   }
  }
  rule.waitUntil(5_000) { !c.allowed || rule.onAllNodesWithTag("exec-host-ssh:work").fetchSemanticsNodes().isNotEmpty() }
 }
 private fun n(t:String)=rule.onNodeWithTag(t)
 @Test fun hostConnectsShowsDirectoryAndClosesAfterStandInPick(){show();n("exec-host-ssh:work").performClick();rule.waitUntil(5_000){carrier.listCount==1};n("exec-host-path").assertTextEquals("/remote");n("exec-host-child-project").performClick();rule.waitUntil(5_000){carrier.listCount==2};n("exec-host-pick").performClick();rule.waitUntil(5_000){picked.isNotEmpty()};assertEquals(listOf("/stand-in/project"),picked);assertEquals(JsonObject(mapOf("handle" to JsonPrimitive("ssh:work"),"cwd" to JsonPrimitive("/remote/project"))),carrier.calls.last{it.first.endsWith("createWorkspace")}.second);n("exec-hosts").assertDoesNotExist()}
 @Test fun connectEndsBeforeListAndCancelAvoidsList(){val gate=CompletableDeferred<Unit>();show(Fake(this,gate=gate));n("exec-host-ssh:work").performClick();rule.waitUntil(5_000){rule.onAllNodesWithTag("exec-host-cancel").fetchSemanticsNodes().isNotEmpty()};assertEquals(0,carrier.listCount);n("exec-host-path").assertDoesNotExist();n("exec-host-cancel").performClick();rule.waitUntil(5_000){rule.onAllNodesWithTag("exec-host-ssh:work").fetchSemanticsNodes().isNotEmpty()};assertEquals(0,carrier.listCount);gate.complete(Unit)}
 @Test fun connectErrorOffersRetryAndBack(){show(Fake(this,connectError=true));n("exec-host-ssh:work").performClick();rule.waitUntil(5_000){rule.onAllNodesWithTag("exec-host-retry").fetchSemanticsNodes().isNotEmpty()};n("exec-host-retry").performClick();rule.waitUntil(5_000){opened.count{it.first=="execHostOption/connect"}==2};n("exec-host-back").performClick();rule.waitUntil(5_000){rule.onAllNodesWithTag("exec-host-ssh:work").fetchSemanticsNodes().isNotEmpty()}}
 @Test fun listFailureRetriesAndCreateFailureStaysOpen() {
  show(Fake(this, listError = true, createError = true))
  n("exec-host-ssh:work").performClick()
  rule.waitUntil(5_000) { rule.onAllNodesWithTag("exec-host-retry").fetchSemanticsNodes().isNotEmpty() }
  n("exec-host-retry").performClick()
  rule.waitUntil(5_000) { rule.onAllNodesWithTag("exec-host-path").fetchSemanticsNodes().isNotEmpty() }
  n("exec-host-pick").performClick()
  rule.waitUntil(5_000) { rule.onAllNodesWithTag("exec-host-retry").fetchSemanticsNodes().isNotEmpty() }
  rule.waitUntil(5_000) { rule.onAllNodesWithTag("exec-hosts").fetchSemanticsNodes().isNotEmpty() }
  assertEquals(1, carrier.calls.count { it.first == "execHostOption/createWorkspace" })
  assertEquals(emptyList<String>(), picked)
 }
 @Test fun unsupportedHidesExecHostsAndKeepsLocalLocations(){carrier=Fake(this,allowed=false);rule.setContent{DshTheme(darkTheme=false){WorkspaceFolderPicker(carrier,en,{}, {picked+=it;null},{},managedLocal=false,locationsFirst=true)}};rule.waitUntil(5_000){rule.onAllNodesWithTag("folder-location-home").fetchSemanticsNodes().isNotEmpty()};n("exec-hosts").assertDoesNotExist();n("folder-location-home").assertExists()}
 @Test fun backStepsUpDirectoryThenLeavesHostAndWatchErrorOffersRetry() {
  val c = Fake(this, watchErrorOnce = true)
  carrier = c
  rule.setContent {
   DshTheme(darkTheme = false) {
    val visible = remember { mutableStateOf(true) }
    if (visible.value) WorkspaceFolderPicker(c, en, { visible.value = false }, { picked += it; null }, {}, locationsFirst = true)
   }
  }
  rule.waitUntil(5_000) { rule.onAllNodesWithTag("exec-host-watch-retry").fetchSemanticsNodes().isNotEmpty() }
  n("exec-host-watch-retry").performClick()
  rule.waitUntil(5_000) { rule.onAllNodesWithTag("exec-host-ssh:work").fetchSemanticsNodes().isNotEmpty() }
  assertEquals(2, c.watchCount)
  n("exec-host-ssh:work").performClick()
  rule.waitUntil(5_000) { rule.onAllNodesWithTag("exec-host-child-project").fetchSemanticsNodes().isNotEmpty() }
  n("exec-host-child-project").performClick()
  rule.waitUntil(5_000) { c.listCount == 2 }
  n("exec-host-path").assertTextEquals("/remote/project")
  n("exec-host-back").performClick()
  rule.waitUntil(5_000) { c.listCount == 3 }
  n("exec-host-path").assertTextEquals("/remote")
  n("exec-host-back").performClick()
  rule.waitUntil(5_000) { rule.onAllNodesWithTag("exec-host-ssh:work").fetchSemanticsNodes().isNotEmpty() }
 }
}

