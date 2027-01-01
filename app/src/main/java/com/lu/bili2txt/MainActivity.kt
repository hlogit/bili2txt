package com.lu.bili2txt

import android.app.Activity
import android.content.*
import android.net.Uri
import android.os.*
import android.provider.MediaStore
import android.media.*
import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import java.nio.ByteBuffer
import android.view.ViewGroup
import android.widget.*
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.io.*
import java.net.*
import java.text.SimpleDateFormat
import java.util.*

class MainActivity: Activity() {
private lateinit var input: EditText
private lateinit var cbSub: CheckBox
private lateinit var cbVideo: CheckBox
private lateinit var cbAudio: CheckBox
private lateinit var cbTrans: CheckBox
private lateinit var cbLocal: CheckBox
private lateinit var pickLocalBtn: Button
private lateinit var ocrSubtitleBtn: Button
@Volatile private var ocrBusy = false
private lateinit var localFileLabel: TextView
private var selectedLocalUri: Uri? = null
private var selectedLocalName: String? = null
private lateinit var status: TextView
private lateinit var result: TextView
private lateinit var logView: TextView
private lateinit var modelStatus: TextView
private val logBuf = StringBuilder()
private val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
private var buvid3: String? = null
private var buvid4: String? = null
private var currentBvid: String? = null
private var wbiMixinKey: String? = null
private var threadsShareVideos = mutableListOf<String>()
private var threadsShareTitle: String? = null
private var threadsShareCode: String? = null
private var threadsSharePk: String? = null
private var threadsCookieJar = mutableMapOf<String, String>()
private val MODEL_URL = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-base.bin"
private val REQ_PICK_MODEL = 41
private val REQ_PICK_MODEL_FLOW = 42
private val REQ_PICK_LOCAL = 43
@Volatile private var modelLatch: CountDownLatch? = null
@Volatile private var modelChoice: String? = null

override fun onCreate(savedInstanceState: Bundle?) {
super.onCreate(savedInstanceState)
val scroll = ScrollView(this)
val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 40, 40, 40)}
scroll.addView(col)
fun tv(t: String, size: Float = 16f, bold: Boolean = false) = TextView(this).apply {
text = t; textSize = size; if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
}
status = tv("目前：待命", 17f, true)
col.addView(tv("BILI2TXT工具 V15", 24f, true))
col.addView(tv("使用順序：①貼上連結（或勾「手機上影片轉文字稿」選檔案）→ ②勾選要做的事 → ③按開始 → ④複製結果。檔案存到手機 Downloads/BILI2TXT/。本地影片結果不好，可按「抓畫面字幕試試看」再跑一遍比對"))
col.addView(tv("① 貼上B站、抖音、Threads或X分享整段文字或連結", 18f, true))
input = EditText(this).apply { hint = "在這裡貼上B站、抖音、Threads或X分享文字或連結"; minLines = 3; gravity = android.view.Gravity.TOP}
col.addView(input)
val pasteBtn = Button(this).apply { text = "① 貼上剪貼簿內容"}
pasteBtn.setOnClickListener {
val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
val t = cm.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()?: ""
if (t.isEmpty()) toast("剪貼簿是空的") else { input.setText(t); log("已貼上剪貼簿 ${t.length} 字")}
}
col.addView(pasteBtn)
col.addView(tv("② 勾選要做的事（可多選）", 18f, true))
cbSub = CheckBox(this).apply { text = "只抓字幕（有字幕才抓得到）"; isChecked = true}
cbVideo = CheckBox(this).apply { text = "下載影片（有聲，影音合併）"}
cbAudio = CheckBox(this).apply { text = "下載音訊（另外存一份音訊檔到 Downloads/BILI2TXT/）"}
cbTrans = CheckBox(this).apply { text = "轉文字稿（先抓字幕；沒有字幕會自動下載音訊本地辨識，不必另外勾下載音訊）"}
cbLocal = CheckBox(this).apply { text = "手機上影片轉文字稿（選手機裡的影片或音訊檔，不用連結）"}
col.addView(cbSub); col.addView(cbVideo); col.addView(cbAudio); col.addView(cbTrans); col.addView(cbLocal)
pickLocalBtn = Button(this).apply { text = "選擇手機上的影片／音訊檔"; visibility = android.view.View.GONE }
pickLocalBtn.setOnClickListener {
val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"
putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("video/*", "audio/*"))
}
startActivityForResult(i, REQ_PICK_LOCAL)
}
col.addView(pickLocalBtn)
localFileLabel = tv("還沒有選檔案"); localFileLabel.visibility = android.view.View.GONE
col.addView(localFileLabel)
ocrSubtitleBtn = Button(this).apply { text = "抓畫面字幕試試看（辨識影片畫面裡燒入的字幕）"; visibility = android.view.View.GONE }
ocrSubtitleBtn.setOnClickListener {
val uri = selectedLocalUri
if (uri == null) { toast("先按選擇檔案，選手機上的影片檔"); log("按了抓畫面字幕，但還沒有選檔案") }
else if (ocrBusy) { toast("畫面字幕辨識中，請等它跑完") }
else {
val name = selectedLocalName ?: "手機上檔案"
Thread { workScreenSubtitle(uri, name) }.start()
}
}
cbLocal.setOnCheckedChangeListener { _, checked ->
pickLocalBtn.visibility = if (checked) android.view.View.VISIBLE else android.view.View.GONE
localFileLabel.visibility = if (checked) android.view.View.VISIBLE else android.view.View.GONE
ocrSubtitleBtn.visibility = if (checked) android.view.View.VISIBLE else android.view.View.GONE
if (checked) {
cbSub.isChecked = false; cbVideo.isChecked = false; cbAudio.isChecked = false; cbTrans.isChecked = false
log("勾選手機上影片轉文字稿（單選，連結項目已取消），請按選擇檔案")
}
}
for (cb in listOf(cbSub, cbVideo, cbAudio, cbTrans)) {
cb.setOnCheckedChangeListener { _, checked -> if (checked && cbLocal.isChecked) cbLocal.isChecked = false }
}
col.addView(tv("③ 按開始，程式自己做完", 18f, true))
val startBtn = Button(this).apply { text = "③ 開始"}
startBtn.setOnClickListener { startWork()}
col.addView(startBtn)
col.addView(ocrSubtitleBtn)
// 狀態框固定在畫面下方，捲動時也看得到（見 setContentView 前）
col.addView(tv("Whisper模型（轉文字稿用，約148MB，只下載一次）", 18f, true))
modelStatus = tv(""); col.addView(modelStatus); refreshModelStatus()
val dlModel = Button(this).apply { text = "下載模型（第一次用才需要）"}
dlModel.setOnClickListener { downloadModel()}
col.addView(dlModel)
val pickModel = Button(this).apply { text = "指定手機上已有的模型檔"}
pickModel.setOnClickListener {
val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"}
startActivityForResult(i, REQ_PICK_MODEL)
}
col.addView(pickModel)
col.addView(tv("④ 結果文字（在這裡複製）", 18f, true))
result = tv("（還沒有結果）"); result.setTextIsSelectable(true); col.addView(result)
val copyResult = Button(this).apply { text = "④ 複製結果文字"}
copyResult.setOnClickListener { copyText(result.text.toString(), "結果文字已複製")}
col.addView(copyResult)
col.addView(tv("記錄（出問題時複製這段貼給木木，不用截圖）", 18f, true))
logView = tv(""); logView.setTextIsSelectable(true); col.addView(logView)
val logBtnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
val copyLog = Button(this).apply { text = "複製記錄文字"
layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) }
copyLog.setOnClickListener { copyText(logBuf.toString(), "記錄已複製")}
val clearLog = Button(this).apply { text = "清除記錄"
layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) }
clearLog.setOnClickListener {
synchronized(logBuf) { logBuf.setLength(0) }
logView.text = ""
log("記錄已清除（BILI2TXT工具 V15），可以重新跑一次拿新記錄")
toast("記錄已清除")
}
logBtnRow.addView(copyLog); logBtnRow.addView(clearLog)
col.addView(logBtnRow)
// 固定在下方的狀態框：目前在做什麼，捲動時也一直看得到
val statusBox = LinearLayout(this).apply {
orientation = LinearLayout.VERTICAL; setPadding(40, 24, 40, 24)
background = android.graphics.drawable.GradientDrawable().apply {
setColor(0xFFFFF3E0.toInt()); setStroke(3, 0xFFE65100.toInt()); cornerRadius = 16f }
}
statusBox.addView(status)
val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
scroll.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
root.addView(scroll)
root.addView(statusBox)
setContentView(root)
log("BILI2TXT工具 V15 啟動，Android ${Build.VERSION.RELEASE}，${Build.MODEL}")
handleIntent(intent)
}

override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); handleIntent(intent)}

private fun handleIntent(intent: Intent?) {
if (intent?.action == Intent.ACTION_SEND) {
val t = intent.getStringExtra(Intent.EXTRA_TEXT)?: ""
if (t.isNotEmpty()) { input.setText(t); log("收到分享文字 ${t.length} 字")}
}
}

private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
private fun copyText(s: String, msg: String) {
val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
cm.setPrimaryClip(ClipData.newPlainText("bili2txt", s)); toast(msg)
}
private fun log(s: String) {
val time = SimpleDateFormat("HH:mm:ss", Locale.TAIWAN).format(Date())
val line = "[$time] $s"
synchronized(logBuf) { logBuf.append(line).append("\n")}
runOnUiThread { logView.text = logBuf.toString()}
}
private fun setStatus(s: String, orange: Boolean = false) = runOnUiThread {
status.text = "目前：$s"
status.setTextColor(if (orange) 0xFFE65100.toInt() else 0xFF000000.toInt())
if (orange) status.setTypeface(status.typeface, android.graphics.Typeface.BOLD)
else status.setTypeface(status.typeface, android.graphics.Typeface.NORMAL)
}

private fun modelFile() = File(getExternalFilesDir(null), "ggml-base.bin")
private fun refreshModelStatus() {
val f = modelFile()
modelStatus.text = if (f.exists() && f.length() > 1000000)
"模型狀態：已備好（${f.length() / 1024 / 1024} MB）" else "模型狀態：還沒有模型"
}

private fun downloadModel() {
Thread {
try {
setStatus("下載模型中…"); log("開始下載模型 $MODEL_URL")
val tmp = File(getExternalFilesDir(null), "ggml-base.bin.part")
downloadTo(MODEL_URL, tmp, "模型")
tmp.renameTo(modelFile()); runOnUiThread { refreshModelStatus()}
log("模型下載完成 ${modelFile().length() / 1024 / 1024} MB"); setStatus("模型下載完成")
} catch (e: Exception) { log("模型下載失敗：${e.message}"); setStatus("模型下載失敗，看記錄")}
}.start()
}

override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
super.onActivityResult(requestCode, resultCode, data)
if (requestCode == REQ_PICK_LOCAL) {
if (resultCode == RESULT_OK) {
val uri = data?.data
if (uri != null) {
try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (e: Exception) { }
var name = "手機上檔案"; var size = -1L
try {
contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME, android.provider.OpenableColumns.SIZE), null, null, null)?.use { c ->
if (c.moveToFirst()) {
name = c.getString(0) ?: name
if (!c.isNull(1)) size = c.getLong(1)
}
}
} catch (e: Exception) { }
selectedLocalUri = uri; selectedLocalName = name
localFileLabel.text = "已選檔案：$name" + if (size > 0) "（${size / 1024} KB）" else ""
log("已選手機上檔案：$name" + if (size > 0) "（${size / 1024} KB）" else "")
toast("已選檔案：$name")
}
} else {
log("取消選擇手機上檔案")
}
return
}
if ((requestCode == REQ_PICK_MODEL || requestCode == REQ_PICK_MODEL_FLOW) && resultCode == RESULT_OK) {
val uri = data?.data?: return
Thread {
try {
setStatus("複製模型檔中…")
contentResolver.openInputStream(uri)!!.use { ins ->
FileOutputStream(modelFile()).use { outs -> ins.copyTo(outs)}
}
runOnUiThread { refreshModelStatus()}
log("已指定模型檔，複製完成 ${modelFile().length() / 1024 / 1024} MB"); setStatus("模型已備好")
} catch (e: Exception) { log("模型檔複製失敗：${e.message}"); setStatus("模型檔複製失敗")}
finally { if (requestCode == REQ_PICK_MODEL_FLOW) { modelChoice = "picked"; modelLatch?.countDown() } }
}.start()
} else if (requestCode == REQ_PICK_MODEL_FLOW) {
modelChoice = "cancel"; modelLatch?.countDown()
}
}

private fun startWork() {
val text = input.text.toString()
val optSub = cbSub.isChecked; val optVideo = cbVideo.isChecked
val optAudio = cbAudio.isChecked; val optTrans = cbTrans.isChecked
val optLocal = cbLocal.isChecked
if (!optSub && !optVideo && !optAudio && !optTrans && !optLocal) { toast("至少勾一項"); return}
if (optLocal && selectedLocalUri == null) { toast("先按選擇檔案，選手機上的影片或音訊檔"); return}
var linkWork = optSub || optVideo || optAudio || optTrans
if (linkWork && text.isBlank() && optLocal) {
linkWork = false
log("沒有貼連結，這次只做手機上影片轉文字稿，其他勾選不做")
}
if (linkWork && text.isBlank()) { toast("先貼上連結"); return}
val chosen = listOfNotNull(
if (optSub) "只抓字幕" else null,
if (optVideo) "下載影片" else null,
if (optAudio) "下載音訊" else null,
if (optTrans) "轉文字稿" else null,
if (optLocal) "手機上影片轉文字稿" else null).joinToString("、")
log("勾選：$chosen")
val localUri = selectedLocalUri; val localName = selectedLocalName
Thread {
if (optLocal && localUri != null) workLocalFile(localUri, localName ?: "手機上檔案")
if (linkWork) work(text, optSub, optVideo, optAudio, optTrans)
}.start()
}


// V10: 抓畫面字幕試試看 — 每秒截一幀，ML Kit 中文 OCR 辨識畫面下半部，去連續重複
private fun workScreenSubtitle(uri: Uri, name: String) {
ocrBusy = true
runOnUiThread { ocrSubtitleBtn.isEnabled = false }
val retriever = MediaMetadataRetriever()
var recognizer: com.google.mlkit.vision.text.TextRecognizer? = null
try {
setStatus("抓畫面字幕中…（每秒截一幀辨識）")
log("抓畫面字幕試試看：$name")
val title = name.substringBeforeLast('.', name).ifEmpty { "手機上檔案" }
val safeTitle = title.replace(Regex("""[\\/:*?"<>|]"""), "_").take(60)
val stamp = SimpleDateFormat("yyyyMMddHHmm", Locale.TAIWAN).format(Date())
retriever.setDataSource(this, uri)
val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
?: throw Exception("讀不到影片長度，這個檔案可能不是影片（音訊檔沒有畫面字幕可抓）")
if (durationMs <= 0) throw Exception("影片長度是0，抓不到畫面")
val vw = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
val vh = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
log("影片長度 ${durationMs / 1000} 秒，畫面 ${vw}x${vh}，每隔1秒截一幀辨識下半部")
recognizer = TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
val kept = mutableListOf<Pair<Long, String>>()
var lastNorm = ""
var frames = 0; var frameFails = 0; var ocrFails = 0
var tMs = 0L
while (tMs <= durationMs) {
frames++
try {
val frame = retriever.getFrameAtTime(tMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST)
if (frame == null) { frameFails++ }
else {
val cropY = frame.height / 2
var crop = Bitmap.createBitmap(frame, 0, cropY, frame.width, frame.height - cropY)
if (frame !== crop) frame.recycle()
if (crop.width > 1280) {
val scaled = Bitmap.createScaledBitmap(crop, 1280, maxOf(1, crop.height * 1280 / crop.width), true)
if (scaled !== crop) { crop.recycle(); crop = scaled }
}
val text = ocrBitmap(recognizer, crop)
crop.recycle()
if (text == null) ocrFails++
else {
val clean = text.replace(Regex("""\s+"""), " ").trim()
val norm = clean.replace(Regex("""[\s\p{Punct}，。！？、；：「」『』（）…—·]"""), "")
if (clean.isNotEmpty() && norm.length >= 2 && !similarNorm(norm, lastNorm)) {
kept.add(tMs to clean); lastNorm = norm
}
}
}
} catch (e: Exception) { frameFails++; log("第 ${tMs / 1000} 秒截幀/辨識失敗：${e.message}") }
if (frames % 20 == 0) {
log("畫面字幕進度：第 ${tMs / 1000}/${durationMs / 1000} 秒，已抓到 ${kept.size} 行")
setStatus("抓畫面字幕中… ${tMs / 1000}/${durationMs / 1000} 秒，已抓 ${kept.size} 行")
}
tMs += 1000
}
log("畫面字幕辨識完成：共截 $frames 幀，截不到 $frameFails 幀，OCR失敗 $ocrFails 幀，去重複後 ${kept.size} 行")
val sb = StringBuilder()
sb.append(title).append("\n手機上檔案：").append(name)
.append("\n（畫面字幕OCR：每秒截一幀，辨識畫面下半部，去掉連續重複）\n\n")
if (kept.isEmpty()) {
sb.append("（沒有辨識到畫面字幕。可能這支影片畫面沒有燒入字幕，或字幕不在畫面下半部，或字太小。）\n")
} else {
for ((ms, line) in kept) {
val mm = (ms / 60000).toInt(); val ss = ((ms / 1000) % 60).toInt()
sb.append(String.format(Locale.TAIWAN, "[%02d:%02d] ", mm, ss)).append(line).append("\n")
}
}
val txt = sb.toString()
val tmp = File(cacheDir, "screen-subtitle.txt"); tmp.writeText(txt)
val saved = saveToDownloads(tmp, "$safeTitle-本地檔案-畫面字幕-$stamp.txt", "text/plain")
runOnUiThread { result.text = txt + "\n（畫面字幕檔：Downloads/BILI2TXT/$saved，之前的文字稿檔案還在，可以兩個比對）" }
setStatus("完成"); log("畫面字幕已顯示在結果區，可按複製結果文字；之前的辨識結果檔案保留不動")
} catch (e: Exception) {
log("抓畫面字幕失敗：${e.message}")
setStatus("失敗，看記錄")
runOnUiThread { result.text = "抓畫面字幕失敗：${e.message}\n\n把下方記錄複製貼給木木看。" }
} finally {
try { recognizer?.close() } catch (e: Exception) { }
try { retriever.release() } catch (e: Exception) { }
ocrBusy = false
runOnUiThread { ocrSubtitleBtn.isEnabled = true }
}
}

private fun ocrBitmap(recognizer: com.google.mlkit.vision.text.TextRecognizer, bmp: Bitmap): String? {
val latch = CountDownLatch(1)
var out: String? = null
recognizer.process(InputImage.fromBitmap(bmp, 0))
.addOnSuccessListener { res ->
val lines = mutableListOf<Pair<Int, String>>()
for (block in res.textBlocks) for (line in block.lines) {
val t = line.text.trim()
if (t.isNotEmpty()) lines.add((line.boundingBox?.top ?: 0) to t)
}
out = lines.sortedBy { it.first }.joinToString(" ") { it.second }
latch.countDown()
}
.addOnFailureListener { e -> log("OCR失敗：${e.message}"); latch.countDown() }
latch.await()
return out
}

// 正規化後相同、或編輯距離很小（OCR抖動），就算同一行字幕
private fun similarNorm(a: String, b: String): Boolean {
if (b.isEmpty()) return false
if (a == b) return true
val maxLen = maxOf(a.length, b.length)
if (maxLen == 0) return true
if (kotlin.math.abs(a.length - b.length) > maxOf(2, maxLen / 4)) return false
var prev = IntArray(b.length + 1) { it }
for (i in 1..a.length) {
val cur = IntArray(b.length + 1); cur[0] = i
for (j in 1..b.length) {
cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
}
prev = cur
}
return prev[b.length].toDouble() / maxLen <= 0.18
}

// V9: 手機上影片/音訊檔直接轉文字稿，接既有模型+Whisper流程
private fun workLocalFile(uri: Uri, name: String) {
var cacheFile: File? = null
try {
setStatus("讀取手機上檔案中…")
log("手機上影片轉文字稿：$name")
val title = name.substringBeforeLast('.', name).ifEmpty { "手機上檔案" }
val safeTitle = title.replace(Regex("""[\\/:*?"<>|]"""), "_").take(60)
val stamp = SimpleDateFormat("yyyyMMddHHmm", Locale.TAIWAN).format(Date())
val ext = name.substringAfterLast('.', "").lowercase(Locale.US)
.filter { it.isLetterOrDigit() }.take(8).ifEmpty { "mp4" }
val tmp = File(cacheDir, "local-input.$ext")
cacheFile = tmp
contentResolver.openInputStream(uri)?.use { ins ->
FileOutputStream(tmp).use { outs -> ins.copyTo(outs) }
} ?: throw Exception("讀不到選的檔案，請重新選擇檔案")
if (tmp.length() == 0L) throw Exception("選的檔案是空的（0位元組）")
log("檔案已讀入：$name（${tmp.length() / 1024} KB），原檔不動")
ensureModelForFlow()
transcribeAudio(tmp, title, safeTitle, stamp, "手機上檔案：$name", "本地檔案", "手機上原檔：$name")
setStatus("完成"); log("手機上檔案轉文字稿完成")
} catch (e: Exception) {
log("手機上檔案轉文字稿失敗：${e.message}")
setStatus("失敗，看記錄")
runOnUiThread { result.text = "失敗：${e.message}\n\n把下方記錄複製貼給木木看。"}
} finally {
cacheFile?.delete()
}
}

private fun work(text: String, optSub: Boolean, optVideo: Boolean, optAudio: Boolean, optTrans: Boolean) {
try {
setStatus("解析連結中…")
val url = extractUrl(text)?: throw Exception("找不到網址，請貼整段分享文字或連結")
log("辨識到的網址：$url")
if (url.contains("douyin.com") || url.contains("iesdouyin.com")) {
log("辨識為抖音連結，走抖音下載流程")
workDouyin(text, url, optSub, optVideo, optAudio, optTrans)
return
}
if (url.contains("threads.net") || url.contains("threads.com")) {
log("辨識為Threads連結，走Threads下載流程")
workThreads(text, url, optSub, optVideo, optAudio, optTrans)
return
}
if (url.contains("x.com/") || url.contains("twitter.com/") || url.contains("t.co/")) {
log("辨識為X/Twitter連結，走X下載流程")
workX(text, url, optSub, optVideo, optAudio, optTrans)
return
}
val finalUrl = resolveRedirect(url)
log("展開後網址：$finalUrl")
val bvid = Regex("""BV[0-9A-Za-z]{10}""").find(finalUrl)?.value
?: Regex("""BV[0-9A-Za-z]{10}""").find(text)?.value
?: throw Exception("找不到BV號，這個連結可能不是影片頁")
log("BV號：$bvid"); currentBvid = bvid
val view = try { getJson("https://api.bilibili.com/x/web-interface/view?bvid=$bvid", "view") }
catch (e: Exception) { log("view 一般版失敗（${e.message}），改試 WBI 簽名版"); getJson(wbiUrl("https://api.bilibili.com/x/web-interface/wbi/view", mapOf("bvid" to bvid)), "wbi/view") }
if (view.optInt("code")!= 0) throw Exception("B站回錯誤 code=${view.optInt("code")} ${view.optString("message")}")
val data = view.getJSONObject("data")
val title = data.optString("title", bvid)
val cid = data.optLong("cid")
log("標題：$title"); log("cid：$cid，長度 ${data.optInt("duration")} 秒")
val safeTitle = title.replace(Regex("""[\\/:*?"<>|]"""), "_").take(60)
val stamp = SimpleDateFormat("yyyyMMddHHmm", Locale.TAIWAN).format(Date())
val localFiles = findLocalFiles(bvid)
if (localFiles.isNotEmpty()) log("本地已有這支影片的檔案：" + localFiles.joinToString("、") { it.first })
val localTranscript = localFiles.firstOrNull { it.first.contains("文字稿") && it.first.endsWith(".txt") }
val localSubtitle = localFiles.firstOrNull { it.first.contains("字幕") && it.first.endsWith(".txt") }
val localAudio = localFiles.firstOrNull { it.first.contains("音訊") && (it.first.endsWith(".m4a") || it.first.endsWith(".mp3")) }
val localVideo = localFiles.firstOrNull { it.first.contains("影片有聲") && it.first.endsWith(".mp4") }
var savedMediaName: String? = localVideo?.first ?: localAudio?.first

var subFound = false
var wantTrans = optTrans
if ((optSub || optTrans) && localTranscript != null) {
log("重用本地文字稿，不下載不辨識：Downloads/BILI2TXT/${localTranscript.first}")
val txt = readLocalText(localTranscript.second)
runOnUiThread { result.text = txt + "\n（重用本地文字稿：${localTranscript.first}）" }
subFound = true
} else if (optSub || optTrans) {
if (localSubtitle != null) {
log("重用本地字幕檔，不重新抓字幕：Downloads/BILI2TXT/${localSubtitle.first}")
val txt = readLocalText(localSubtitle.second)
runOnUiThread { result.text = txt }
subFound = true
} else {
subFound = fetchSubtitle(bvid, cid, title, safeTitle, stamp, url, optTrans)
}
if (optTrans && subFound) log("轉文字稿：已有字幕，直接用字幕當文字稿，不用本地辨識")
if (optTrans && !subFound) {
log("這個影片沒有字幕，改用本地辨識")
setStatus("這個影片沒有字幕，改用本地辨識", orange = true)
}
if (optSub && !optTrans && !subFound) {
log("只抓字幕：這個影片沒有字幕，跳出詢問要不要改用本地辨識")
setStatus("這個影片沒有字幕，要改用本地辨識轉文字稿嗎？", orange = true)
if (askLocalTranscribe()) {
wantTrans = true
log("你選了開始本地辨識，繼續自動流程：下載音訊、模型、辨識")
setStatus("這個影片沒有字幕，改用本地辨識", orange = true)
} else {
log("你選了不要本地辨識，這次不轉文字稿")
runOnUiThread { result.text = "這個影片沒有字幕。你選了不要本地辨識，所以沒有文字稿。下次勾「轉文字稿」會自動本地辨識。"}
}
}
}
val needTranscribe = wantTrans && !subFound
var audioFile: File? = null
val needVideoDl = optVideo && localVideo == null
if (optVideo && localVideo != null) log("重用本地影片檔，不重新下載：Downloads/BILI2TXT/${localVideo.first}")
if (optAudio && localAudio != null) log("重用本地音訊檔，不重新下載：Downloads/BILI2TXT/${localAudio.first}")
val needAudioDl = needVideoDl || (optAudio && localAudio == null) || (needTranscribe && localAudio == null && localVideo == null)
if (needVideoDl || needAudioDl) {
val play = try { getJson(wbiUrl("https://api.bilibili.com/x/player/wbi/playurl", mapOf("bvid" to bvid, "cid" to cid.toString(), "qn" to "64", "fnval" to "16", "fourk" to "1")), "wbi/playurl") }
catch (e: Exception) { log("wbi/playurl 失敗（${e.message}），改試一般版"); getJson("https://api.bilibili.com/x/player/playurl?bvid=$bvid&cid=$cid&qn=64&fnval=16&fourk=1", "playurl") }
if (play.optInt("code")!= 0) throw Exception("播放位址API錯誤 code=${play.optInt("code")} ${play.optString("message")}")
val dash = play.getJSONObject("data").optJSONObject("dash")
?: throw Exception("沒有dash串流，可能需要登入或地區限制")
var videoTmp: File? = null
if (needVideoDl) {
val vids = dash.getJSONArray("video")
var best: JSONObject? = null
// Prefer AVC (avc1) <=720p for MediaMuxer compatibility, then any codec <=720p, then smallest AVC.
for (i in 0 until vids.length()) {
val v = vids.getJSONObject(i)
if (v.optString("codecs").startsWith("avc1") && v.optInt("height") in 1..720 &&
(best == null || v.optInt("bandwidth") > best!!.optInt("bandwidth"))) best = v
}
if (best == null) {
for (i in 0 until vids.length()) {
val v = vids.getJSONObject(i)
if (v.optInt("height") in 1..720 && (best == null || v.optInt("bandwidth") > best!!.optInt("bandwidth"))) best = v
}
if (best != null) log("注意：沒有AVC影片串流，改用 ${best!!.optString("codecs")}，合併可能失敗，失敗會分開存影音檔")
}
if (best == null) {
for (i in 0 until vids.length()) {
val v = vids.getJSONObject(i)
if (v.optString("codecs").startsWith("avc1") &&
(best == null || v.optInt("height") < best!!.optInt("height"))) best = v
}
if (best == null) best = vids.getJSONObject(0)
log("注意：沒有720p以下串流，改用 ${best!!.optInt("width")}x${best!!.optInt("height")} ${best!!.optString("codecs")}")
}
log("影片串流 ${best!!.optInt("width")}x${best!!.optInt("height")} ${best!!.optString("codecs")}")
videoTmp = File(cacheDir, "video.m4s")
downloadStream(streamUrls(best!!), videoTmp, "影片")
}
if (needAudioDl) {
val auds = dash.getJSONArray("audio")
var best: JSONObject? = null
// Prefer AAC (mp4a) for MediaMuxer compatibility.
for (i in 0 until auds.length()) {
val a = auds.getJSONObject(i)
if (a.optString("codecs").startsWith("mp4a") &&
(best == null || a.optInt("bandwidth") > best!!.optInt("bandwidth"))) best = a
}
if (best == null) {
for (i in 0 until auds.length()) {
val a = auds.getJSONObject(i)
if (best == null || a.optInt("bandwidth") > best!!.optInt("bandwidth")) best = a
}
log("注意：沒有AAC音訊串流，改用 ${best!!.optString("codecs")}，合併可能失敗，失敗會分開存影音檔")
}
log("音訊串流 ${best!!.optString("codecs")}")
val tmp = File(cacheDir, "audio.m4s")
downloadStream(streamUrls(best!!), tmp, "音訊")
audioFile = tmp
val savedAudio = saveToDownloads(tmp, "$safeTitle-$bvid-音訊-$stamp.m4a", "audio/mp4")
log("音訊檔已保留在 Downloads/BILI2TXT/$savedAudio，辨識完不會刪除")
if (savedMediaName == null) savedMediaName = savedAudio
}
if (needVideoDl && videoTmp != null && audioFile != null) {
setStatus("影音合併中…")
val merged = File(cacheDir, "merged.mp4")
try {
muxAv(videoTmp, audioFile, merged)
savedMediaName = saveToDownloads(merged, "$safeTitle-$bvid-影片有聲-$stamp.mp4", "video/mp4")
log("有聲影片合併完成，已存檔")
} catch (e: Exception) {
log("影音合併失敗：${e.message}。改分開存無聲影片和音訊檔，聲音在音訊檔裡。")
saveToDownloads(videoTmp, "$safeTitle-$bvid-影片無聲-$stamp.mp4", "video/mp4")
} finally {
merged.delete(); videoTmp.delete()
if (!needTranscribe) audioFile.delete()
}
} else if (audioFile != null && !needTranscribe) {
audioFile.delete()
}
}
if (needTranscribe && audioFile == null && (localAudio != null || localVideo != null)) {
val src = localAudio ?: localVideo!!
log("重用本地檔案辨識，不重新下載：Downloads/BILI2TXT/${src.first}")
val tmp = File(cacheDir, "audio.m4s")
contentResolver.openInputStream(src.second)?.use { inp -> tmp.outputStream().use { inp.copyTo(it) } }
?: throw Exception("讀不到本地檔案 ${src.first}")
audioFile = tmp
savedMediaName = src.first
}
if (needTranscribe) {
if (audioFile == null) throw Exception("音訊沒有下載成功，無法辨識")
ensureModelForFlow()
transcribeAudio(audioFile, title, safeTitle, stamp, url, bvid, savedMediaName)
audioFile.delete()
}
setStatus("完成"); log("全部完成")
} catch (e: Exception) {
log("失敗：${e.message}")
setStatus("失敗，看記錄")
runOnUiThread { result.text = "失敗：${e.message}\n\n把下方記錄複製貼給木木看。"}
}
}

// ===== V8 抖音 =====
private val MOBILE_UA = "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Mobile/15E148 Safari/604.1"

private fun douyinConn(url: String, cookie: String): HttpURLConnection {
val c = URL(url).openConnection() as HttpURLConnection
c.setRequestProperty("User-Agent", MOBILE_UA)
c.setRequestProperty("Accept-Language", "zh-TW,zh;q=0.9")
if (cookie.isNotEmpty()) c.setRequestProperty("Cookie", cookie)
c.connectTimeout = 20000; c.readTimeout = 60000
return c
}

private fun collectCookies(c: HttpURLConnection, jar: MutableMap<String, String>) {
for ((k, vs) in c.headerFields) {
if (k != null && k.equals("Set-Cookie", true)) {
for (v in vs) {
val pair = v.substringBefore(";").trim()
val eq = pair.indexOf('=')
if (eq > 0) jar[pair.substring(0, eq)] = pair.substring(eq + 1)
}
}
}
}

private fun unescapeJsonStr(t: String): String {
var out = t.replace("\\/", "/").replace("\\\"", "\"").replace("\\n", " ").replace("\\\\", "\\")
out = Regex("""\\u([0-9a-fA-F]{4})""").replace(out) { m -> m.groupValues[1].toInt(16).toChar().toString() }
return out.trim()
}

private fun jsonStrField(html: String, field: String): String? {
val m = Regex("\"" + field + "\":\"((?:[^\"\\\\]|\\\\.)*)\"").find(html) ?: return null
return unescapeJsonStr(m.groupValues[1]).ifEmpty { null }
}

private fun workDouyin(text: String, url: String, optSub: Boolean, optVideo: Boolean, optAudio: Boolean, optTrans: Boolean) {
setStatus("解析抖音連結中…")
val jar = mutableMapOf<String, String>()
var current = url
var finalUrl = url
for (hop in 0 until 6) {
val cookie = jar.entries.joinToString("; ") { "${it.key}=${it.value}" }
val c = douyinConn(current, cookie); c.instanceFollowRedirects = false
val code = c.responseCode
collectCookies(c, jar)
log("抖音跳轉 $hop：${hostOf(current)} HTTP $code")
if (code in 301..308) {
val loc = c.getHeaderField("Location") ?: break
current = if (loc.startsWith("http")) loc else URL(URL(current), loc).toString()
finalUrl = current
c.disconnect()
} else { c.disconnect(); break }
}
log("展開後網址：$finalUrl")
val cookie = jar.entries.joinToString("; ") { "${it.key}=${it.value}" }
if (jar.isNotEmpty()) log("已取得抖音 cookie（${jar.keys.joinToString("、")}，值不寫入記錄）")
setStatus("抓抖音分享頁中…")
val hc = douyinConn(finalUrl, cookie)
val hcode = hc.responseCode
log("抖音分享頁 HTTP $hcode")
if (hcode !in 200..299) throw Exception("抖音分享頁 HTTP $hcode，可能被風控，換個網路或稍後再試")
val html = hc.inputStream.bufferedReader().readText()
log("分享頁 ${html.length / 1024} KB")
val awemeId = Regex("""/share/video/(\d+)""").find(finalUrl)?.groupValues?.get(1)
?: jsonStrField(html, "aweme_id")
?: throw Exception("找不到抖音影片ID，這個連結可能不是影片頁")
log("抖音影片ID：$awemeId")
val videoId = Regex(""""play_addr":\{"uri":"([^"]+)"""").find(html)?.groupValues?.get(1)
?: Regex("""video_id=([0-9A-Za-z]+)""").find(html)?.groupValues?.get(1)
?: throw Exception("分享頁裡找不到影片位址，可能改版了或這支是圖文/私密影片，把記錄貼給木木")
log("video_id：$videoId")
val desc = jsonStrField(html, "desc")
val nickname = jsonStrField(html, "nickname")
val title = desc ?: nickname ?: "抖音影片"
log("標題：$title" + if (desc == null && nickname != null) "（沒有標題，用作者名）" else "")
val safeTitle = title.replace(Regex("""[\\/:*?"<>|]"""), "_").take(60)
val stamp = SimpleDateFormat("yyyyMMddHHmm", Locale.TAIWAN).format(Date())
val localFiles = findLocalFiles(awemeId)
if (localFiles.isNotEmpty()) log("本地已有這支影片的檔案：" + localFiles.joinToString("、") { it.first })
val localTranscript = localFiles.firstOrNull { it.first.contains("文字稿") && it.first.endsWith(".txt") }
val localAudio = localFiles.firstOrNull { it.first.contains("音訊") && (it.first.endsWith(".m4a") || it.first.endsWith(".mp3") || it.first.endsWith(".mp4")) }
val localVideo = localFiles.firstOrNull { it.first.contains("影片有聲") && it.first.endsWith(".mp4") }
var savedMediaName: String? = localVideo?.first ?: localAudio?.first

var subFound = false
var wantTrans = optTrans
if ((optSub || optTrans) && localTranscript != null) {
log("重用本地文字稿，不下載不辨識：Downloads/BILI2TXT/${localTranscript.first}")
val txt = readLocalText(localTranscript.second)
runOnUiThread { result.text = txt + "\n（重用本地文字稿：${localTranscript.first}）" }
subFound = true
} else if (optSub || optTrans) {
log("抖音沒有字幕軌可抓。")
if (optTrans) {
log("這個影片沒有字幕，改用本地辨識")
setStatus("這個影片沒有字幕，改用本地辨識", orange = true)
}
if (optSub && !optTrans) {
log("只抓字幕：抖音沒有字幕，跳出詢問要不要改用本地辨識")
setStatus("這個影片沒有字幕，要改用本地辨識轉文字稿嗎？", orange = true)
if (askLocalTranscribe()) {
wantTrans = true
log("你選了開始本地辨識，繼續自動流程：下載影片、抽音訊、模型、辨識")
setStatus("這個影片沒有字幕，改用本地辨識", orange = true)
} else {
log("你選了不要本地辨識，這次不轉文字稿")
runOnUiThread { result.text = "抖音影片沒有字幕軌。你選了不要本地辨識，所以沒有文字稿。下次勾「轉文字稿」會自動本地辨識。"}
}
}
}
val needTranscribe = wantTrans && !subFound
val needVideoDl = optVideo && localVideo == null
if (optVideo && localVideo != null) log("重用本地影片檔，不重新下載：Downloads/BILI2TXT/${localVideo.first}")
if (optAudio && localAudio != null) log("重用本地音訊檔，不重新下載：Downloads/BILI2TXT/${localAudio.first}")
val needMp4 = needVideoDl || (optAudio && localAudio == null && localVideo == null) ||
(needTranscribe && localAudio == null && localVideo == null)
var mp4Tmp: File? = null
if (needMp4) {
val playUrl = "https://aweme.snssdk.com/aweme/v1/play/?video_id=$videoId&ratio=720p&line=0"
log("下載無水印影片（720p，影音合一不用合併）")
mp4Tmp = File(cacheDir, "douyin.mp4")
downloadDouyin(playUrl, mp4Tmp, cookie)
if (needVideoDl) {
savedMediaName = saveToDownloads(mp4Tmp, "$safeTitle-$awemeId-影片有聲-$stamp.mp4", "video/mp4")
log("抖音影片已存檔（無水印）")
}
}
var audioFile: File? = null
if (optAudio && localAudio == null) {
val srcFile = mp4Tmp ?: localVideo?.let { lv ->
val t = File(cacheDir, "douyin-local.mp4")
contentResolver.openInputStream(lv.second)?.use { inp -> t.outputStream().use { inp.copyTo(it) } }
?: throw Exception("讀不到本地影片 ${lv.first}")
log("從本地影片抽音訊，不重新下載：Downloads/BILI2TXT/${lv.first}")
t
}
if (srcFile != null) {
val m4a = File(cacheDir, "douyin-audio.m4a")
try {
extractAudioTrack(srcFile, m4a)
val savedAudio = saveToDownloads(m4a, "$safeTitle-$awemeId-音訊-$stamp.m4a", "audio/mp4")
log("音訊檔已保留在 Downloads/BILI2TXT/$savedAudio，辨識完不會刪除")
if (savedMediaName == null) savedMediaName = savedAudio
audioFile = m4a
} catch (e: Exception) {
log("抽音訊失敗：${e.message}。改把影片檔當音訊存，聲音在裡面。")
val savedAudio = saveToDownloads(srcFile, "$safeTitle-$awemeId-音訊-$stamp.mp4", "video/mp4")
if (savedMediaName == null) savedMediaName = savedAudio
audioFile = srcFile
}
}
}
if (needTranscribe && audioFile == null) {
audioFile = when {
localAudio != null -> {
log("重用本地音訊辨識，不重新下載：Downloads/BILI2TXT/${localAudio.first}")
val t = File(cacheDir, "douyin-audio.m4a")
contentResolver.openInputStream(localAudio.second)?.use { inp -> t.outputStream().use { inp.copyTo(it) } }
?: throw Exception("讀不到本地音訊 ${localAudio.first}")
savedMediaName = localAudio.first
t
}
mp4Tmp != null -> mp4Tmp
localVideo != null -> {
log("重用本地影片辨識，不重新下載：Downloads/BILI2TXT/${localVideo.first}")
val t = File(cacheDir, "douyin-local.mp4")
contentResolver.openInputStream(localVideo.second)?.use { inp -> t.outputStream().use { inp.copyTo(it) } }
?: throw Exception("讀不到本地影片 ${localVideo.first}")
savedMediaName = localVideo.first
t
}
else -> null
}
}
if (needTranscribe) {
if (audioFile == null) throw Exception("影片沒有下載成功，無法辨識")
ensureModelForFlow()
transcribeAudio(audioFile, title, safeTitle, stamp, url, awemeId, savedMediaName)
}
mp4Tmp?.delete()
if (audioFile != null && audioFile != mp4Tmp) audioFile.delete()
setStatus("完成"); log("全部完成")
}

private fun downloadDouyin(url: String, dest: File, cookie: String) {
var current = url
for (hop in 0 until 6) {
val c = douyinConn(current, cookie)
c.instanceFollowRedirects = false
c.setRequestProperty("Referer", "https://www.iesdouyin.com/")
val code = c.responseCode
log("抖音影片下載：${hostOf(current)} HTTP $code")
if (code in 301..308) {
val loc = c.getHeaderField("Location") ?: throw Exception("抖音下載跳轉沒有位址")
current = if (loc.startsWith("http")) loc else URL(URL(current), loc).toString()
c.disconnect()
continue
}
if (code !in 200..299) throw Exception("抖音影片下載 HTTP $code，換個網路或稍後再試")
val total = c.contentLengthLong
var done = 0L; var lastPct = -1
c.inputStream.use { ins ->
FileOutputStream(dest).use { outs ->
val buf = ByteArray(65536)
while (true) {
val n = ins.read(buf); if (n < 0) break
outs.write(buf, 0, n); done += n
if (total > 0) {
val pct = (done * 100 / total).toInt()
if (pct != lastPct && pct % 10 == 0) { lastPct = pct; setStatus("抖音影片下載中 $pct%"); log("抖音影片 $pct%（${done / 1024}KB/${total / 1024}KB）") }
}
}
}
}
if (done == 0L) throw Exception("抖音影片下載到0位元組")
log("抖音影片下載完成 ${done / 1024} KB")
return
}
throw Exception("抖音影片下載跳轉太多次")
}

private fun extractAudioTrack(src: File, dest: File) {
val ex = MediaExtractor()
var muxer: MediaMuxer? = null
try {
ex.setDataSource(src.absolutePath)
var track = -1
for (i in 0 until ex.trackCount) {
if (ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) { track = i; break }
}
if (track < 0) throw Exception("影片檔裡找不到聲音軌")
ex.selectTrack(track)
val fmt = ex.getTrackFormat(track)
log("抽音訊：${fmt.getString(MediaFormat.KEY_MIME)}")
if (dest.exists()) dest.delete()
muxer = MediaMuxer(dest.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
val outTrack = muxer.addTrack(fmt)
muxer.start()
var buf = ByteBuffer.allocate(1024 * 1024)
val info = MediaCodec.BufferInfo()
while (true) {
val size = ex.sampleSize.toInt()
if (size < 0) break
if (size > buf.capacity()) buf = ByteBuffer.allocate(size)
buf.clear()
val read = ex.readSampleData(buf, 0)
if (read < 0) break
info.offset = 0; info.size = read
info.presentationTimeUs = maxOf(0L, ex.sampleTime)
info.flags = if (ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
muxer.writeSampleData(outTrack, buf, info)
if (!ex.advance()) break
}
muxer.stop()
log("音訊抽出完成 ${dest.length() / 1024} KB")
} finally {
try { muxer?.release() } catch (e: Exception) { }
ex.release()
}
}

private fun muxAv(videoFile: File, audioFile: File, outFile: File) {
val vEx = MediaExtractor(); val aEx = MediaExtractor()
var muxer: MediaMuxer? = null
try {
vEx.setDataSource(videoFile.absolutePath)
aEx.setDataSource(audioFile.absolutePath)
var vTrack = -1; var aTrack = -1
for (i in 0 until vEx.trackCount) {
if (vEx.getTrackFormat(i).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true) { vTrack = i; break }
}
for (i in 0 until aEx.trackCount) {
if (aEx.getTrackFormat(i).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) { aTrack = i; break }
}
if (vTrack < 0) throw Exception("影片檔裡找不到影像軌")
if (aTrack < 0) throw Exception("音訊檔裡找不到聲音軌")
vEx.selectTrack(vTrack); aEx.selectTrack(aTrack)
val vFmt = vEx.getTrackFormat(vTrack); val aFmt = aEx.getTrackFormat(aTrack)
log("合併：影像 ${vFmt.getString(MediaFormat.KEY_MIME)}，聲音 ${aFmt.getString(MediaFormat.KEY_MIME)}")
if (outFile.exists()) outFile.delete()
muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
val vOut = muxer.addTrack(vFmt); val aOut = muxer.addTrack(aFmt)
if (vFmt.containsKey(MediaFormat.KEY_ROTATION)) {
try { muxer.setOrientationHint(vFmt.getInteger(MediaFormat.KEY_ROTATION)) } catch (e: Exception) { }
}
muxer.start()
val durationUs = maxOf(
if (vFmt.containsKey(MediaFormat.KEY_DURATION)) vFmt.getLong(MediaFormat.KEY_DURATION) else 0L,
if (aFmt.containsKey(MediaFormat.KEY_DURATION)) aFmt.getLong(MediaFormat.KEY_DURATION) else 0L)
var buf = ByteBuffer.allocate(2 * 1024 * 1024)
val info = MediaCodec.BufferInfo()
var vDone = false; var aDone = false; var lastPct = -1
while (!vDone || !aDone) {
val vTime = if (vDone) Long.MAX_VALUE else vEx.sampleTime
val aTime = if (aDone) Long.MAX_VALUE else aEx.sampleTime
if (vTime < 0 && aTime < 0) break
val useVideo = vTime <= aTime
val ex = if (useVideo) vEx else aEx
val size = ex.sampleSize.toInt()
if (size < 0) { if (useVideo) vDone = true else aDone = true; continue }
if (size > buf.capacity()) buf = ByteBuffer.allocate(size)
buf.clear()
val read = ex.readSampleData(buf, 0)
if (read < 0) { if (useVideo) vDone = true else aDone = true; continue }
info.offset = 0; info.size = read
info.presentationTimeUs = maxOf(0L, ex.sampleTime)
info.flags = if (ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0)
MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
muxer.writeSampleData(if (useVideo) vOut else aOut, buf, info)
if (durationUs > 0) {
val pct = (info.presentationTimeUs * 100 / durationUs).toInt()
if (pct != lastPct && pct % 10 == 0) { lastPct = pct; setStatus("影音合併中 $pct%"); log("合併 $pct%") }
}
if (!ex.advance()) { if (useVideo) vDone = true else aDone = true }
}
muxer.stop()
log("合併完成 ${outFile.length() / 1024} KB")
} finally {
try { muxer?.release() } catch (e: Exception) { }
vEx.release(); aEx.release()
}
}

private fun fetchSubtitle(bvid: String, cid: Long, title: String, safeTitle: String, stamp: String, origUrl: String, transChecked: Boolean): Boolean {
setStatus("抓字幕中…")
val player = try { getJson(wbiUrl("https://api.bilibili.com/x/player/wbi/v2", mapOf("bvid" to bvid, "cid" to cid.toString())), "wbi/player") }
catch (e: Exception) { log("wbi/player 失敗（${e.message}），改試一般版"); getJson("https://api.bilibili.com/x/player/v2?bvid=$bvid&cid=$cid", "player") }
val subs = player.optJSONObject("data")?.optJSONObject("subtitle")?.optJSONArray("subtitles")
if (subs == null || subs.length() == 0) {
log("這個影片沒有字幕可抓（B站沒提供字幕軌）。")
if (!transChecked) runOnUiThread { result.text = "這個影片沒有字幕。改勾「轉文字稿」會自動本地辨識。"}
return false
}
var chosen: JSONObject? = null
for (i in 0 until subs.length()) {
val s = subs.getJSONObject(i)
log("字幕軌：${s.optString("lan_doc")} (${s.optString("lan")})")
if (chosen == null || s.optString("lan").startsWith("zh")) chosen = s
}
var subUrl = chosen!!.optString("subtitle_url")
if (subUrl.startsWith("//")) subUrl = "https:$subUrl"
val subJson = getJson(subUrl, "subtitle")
val body = subJson.optJSONArray("body")?: throw Exception("字幕內容是空的")
val sb = StringBuilder()
sb.append(title).append("\n").append(origUrl).append("\n\n")
for (i in 0 until body.length()) {
val item = body.getJSONObject(i)
val from = item.optDouble("from")
val mm = (from / 60).toInt(); val ss = (from % 60).toInt()
sb.append(String.format(Locale.TAIWAN, "[%02d:%02d] ", mm, ss)).append(item.optString("content")).append("\n")
}
val txt = sb.toString()
val tmp = File(cacheDir, "subtitle.txt"); tmp.writeText(txt)
saveToDownloads(tmp, "$safeTitle-$bvid-字幕-$stamp.txt", "text/plain")
log("字幕抓到 ${body.length()} 句，已存檔")
runOnUiThread { result.text = txt}
return true
}

private fun extractUrl(text: String): String? =
Regex("""https?://[^\s，。！？、；：「」『』（）]+""").find(text)?.value?.trimEnd('.', ',', ')')

private fun isBiliHost(url: String): Boolean {
val h = try { URL(url).host } catch (e: Exception) { "" }
return h.contains("bilibili") || h.contains("bilivideo") || h.contains("hdslb")
}
private fun conn(url: String): HttpURLConnection {
val c = URL(url).openConnection() as HttpURLConnection
c.setRequestProperty("User-Agent", UA)
if (isBiliHost(url)) {
c.setRequestProperty("Referer", if (currentBvid != null) "https://www.bilibili.com/video/$currentBvid/" else "https://www.bilibili.com/")
c.setRequestProperty("Origin", "https://www.bilibili.com")
c.setRequestProperty("Accept", "application/json, text/plain, */*")
c.setRequestProperty("Accept-Language", "zh-TW,zh;q=0.9")
val cookie = listOfNotNull(buvid3?.let { "buvid3=$it" }, buvid4?.let { "buvid4=$it" }).joinToString("; ")
if (cookie.isNotEmpty()) c.setRequestProperty("Cookie", cookie)
}
c.connectTimeout = 20000; c.readTimeout = 60000
return c
}

private fun ensureBuvid(forceRefresh: Boolean = false) {
if (!forceRefresh && buvid3 != null) return
val prefs = getSharedPreferences("bili", MODE_PRIVATE)
if (!forceRefresh) {
buvid3 = prefs.getString("buvid3", null); buvid4 = prefs.getString("buvid4", null)
if (buvid3 != null) { log("使用已儲存的 buvid cookie"); return }
}
try {
if (forceRefresh) { buvid3 = null; buvid4 = null }
val c = conn("https://api.bilibili.com/x/frontend/finger/spi")
val code = c.responseCode
log("API finger/spi HTTP $code")
val body = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.readText() ?: ""
val data = JSONObject(body).optJSONObject("data")
buvid3 = data?.optString("b_3")?.ifEmpty { null }
buvid4 = data?.optString("b_4")?.ifEmpty { null }
if (buvid3 == null) throw Exception("spi 沒有回 buvid")
log("已取得 buvid cookie（值不寫入記錄）")
} catch (e: Exception) {
buvid3 = UUID.randomUUID().toString().uppercase() + String.format(Locale.US, "%05d", Random().nextInt(100000)) + "infoc"
buvid4 = null
log("finger/spi 失敗（${e.message}），改用自行產生的 buvid3")
}
prefs.edit().putString("buvid3", buvid3).putString("buvid4", buvid4).apply()
}

private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20").replace("%7E", "~")
private fun md5(s: String): String = java.security.MessageDigest.getInstance("MD5")
.digest(s.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
private fun wbiUrl(base: String, params: Map<String, String>): String {
ensureBuvid()
if (wbiMixinKey == null) {
val nav = getJson("https://api.bilibili.com/x/web-interface/nav", "nav")
val wbi = nav.optJSONObject("data")?.optJSONObject("wbi_img") ?: throw Exception("nav 沒有 wbi_img")
fun keyOf(u: String) = u.substringAfterLast("/").substringBefore(".")
val raw = keyOf(wbi.optString("img_url")) + keyOf(wbi.optString("sub_url"))
val table = intArrayOf(46,47,18,2,53,8,23,32,15,50,10,31,58,3,45,35,27,43,5,49,33,9,42,19,29,28,14,39,12,38,41,13,37,48,7,16,24,55,40,61,26,17,0,1,60,51,30,4,22,25,54,21,56,59,6,63,57,62,11,36,20,34,44,52)
wbiMixinKey = table.map { raw[it] }.joinToString("").take(32)
log("已取得 WBI 簽名金鑰")
}
val all = params.toMutableMap()
all["wts"] = (System.currentTimeMillis() / 1000).toString()
val query = all.keys.sorted().joinToString("&") { "$it=${enc(all[it]!!)}" }
val rid = md5(query + wbiMixinKey)
return "$base?$query&w_rid=$rid"
}

private fun resolveRedirect(url: String): String {
var current = url
repeat(5) {
val c = conn(current); c.instanceFollowRedirects = false
val code = c.responseCode
if (code in 301..308) {
val loc = c.getHeaderField("Location")?: return current
current = if (loc.startsWith("http")) loc else URL(URL(current), loc).toString()
c.disconnect()
} else { c.disconnect(); return current}
}
return current
}

private fun getJson(url: String, label: String = "api"): JSONObject {
ensureBuvid()
for (attempt in 1..2) {
val c = conn(url)
val code = c.responseCode
log("API $label HTTP $code" + if (attempt > 1) "（重試）" else "")
val stream = if (code in 200..299) c.inputStream else c.errorStream
val body = stream?.bufferedReader()?.readText() ?: ""
if (code == 412) {
if (attempt == 1) { log("$label 被擋 412，重新取得 buvid 後重試一次"); ensureBuvid(true); continue }
throw Exception("B站擋下請求（412，$label）。已換 buvid 重試仍被擋，換個網路或稍後再試。")
}
if (code !in 200..299) throw Exception("HTTP $code（$label）：${body.take(200)}")
return JSONObject(body)
}
throw Exception("API $label 失敗")
}

// V6: Bilibili dash streams carry baseUrl + backupUrl[] on different CDN hosts.
// 567 = CDN anti-hotlink; try every host with root/video Referer variants, then http.
private fun streamUrls(stream: JSONObject): List<String> {
val urls = linkedSetOf<String>()
fun add(u: String?) { if (!u.isNullOrEmpty()) urls.add(if (u.startsWith("//")) "https:$u" else u) }
add(stream.optString("baseUrl").ifEmpty { null })
add(stream.optString("base_url").ifEmpty { null })
for (key in listOf("backupUrl", "backup_url")) {
val arr = stream.optJSONArray(key) ?: continue
for (i in 0 until arr.length()) {
val item = arr.opt(i)
when (item) {
is String -> add(item)
is JSONObject -> { add(item.optString("url").ifEmpty { null }); add(item.optString("baseUrl").ifEmpty { null }) }
}
}
}
return urls.toList()
}

private fun hostOf(url: String): String = try { URL(url).host } catch (e: Exception) { "?" }

private fun connCdn(url: String, referer: String): HttpURLConnection {
val c = URL(url).openConnection() as HttpURLConnection
c.instanceFollowRedirects = true
c.setRequestProperty("User-Agent", UA)
c.setRequestProperty("Referer", referer)
c.setRequestProperty("Origin", "https://www.bilibili.com")
c.setRequestProperty("Accept", "*/*")
c.setRequestProperty("Accept-Encoding", "identity")
c.setRequestProperty("Accept-Language", "zh-TW,zh;q=0.9")
c.setRequestProperty("Range", "bytes=0-")
if (isBiliHost(url)) {
val cookie = listOfNotNull(buvid3?.let { "buvid3=$it" }, buvid4?.let { "buvid4=$it" }).joinToString("; ")
if (cookie.isNotEmpty()) c.setRequestProperty("Cookie", cookie)
}
c.connectTimeout = 20000; c.readTimeout = 60000
return c
}

private fun downloadStream(urls: List<String>, dest: File, label: String) {
if (urls.isEmpty()) throw Exception("${label}串流沒有可用網址")
log("${label}串流可用主機 ${urls.size} 個：${urls.joinToString("、") { hostOf(it) }}")
val rootRef = "https://www.bilibili.com/"
val videoRef = if (currentBvid != null) "https://www.bilibili.com/video/$currentBvid/" else rootRef
// Attempt plan: each host with root Referer, then each host with video-page Referer,
// then http variant of each https host with root Referer. Dedup identical attempts.
val attempts = linkedSetOf<Pair<String, String>>()
for (u in urls) attempts.add(u to rootRef)
for (u in urls) attempts.add(u to videoRef)
for (u in urls) if (u.startsWith("https://")) attempts.add(("http://" + u.removePrefix("https://")) to rootRef)
var lastError = ""
var attemptNo = 0
for ((url, referer) in attempts) {
attemptNo++
val refName = if (referer == rootRef) "根目錄Referer" else "影片頁Referer"
try {
val c = connCdn(url, referer)
val code = c.responseCode
log("${label}下載嘗試 $attemptNo/${attempts.size}：${hostOf(url)}（${if (url.startsWith("https")) "https" else "http"}，$refName）HTTP $code")
if (code != 200 && code != 206) {
lastError = "HTTP $code（${hostOf(url)}）"
try { c.errorStream?.close() } catch (e: Exception) { }
c.disconnect()
continue
}
var total = c.contentLengthLong
val range = c.getHeaderField("Content-Range")
if (range != null && range.contains("/")) total = range.substringAfterLast("/").toLongOrNull() ?: total
var done = 0L; var lastPct = -1
c.inputStream.use { ins ->
FileOutputStream(dest).use { outs ->
val buf = ByteArray(65536)
while (true) {
val n = ins.read(buf); if (n < 0) break
outs.write(buf, 0, n); done += n
if (total > 0) {
val pct = (done * 100 / total).toInt()
if (pct != lastPct && pct % 10 == 0) { lastPct = pct; setStatus("$label 下載中 $pct%"); log("$label $pct%（${done / 1024}KB/${total / 1024}KB）") }
}
}
}
}
if (done == 0L) { lastError = "下載到0位元組（${hostOf(url)}）"; log("${label}嘗試 $attemptNo 下載到0位元組，換下一個主機"); continue }
log("${label}下載完成 ${done / 1024} KB（主機 ${hostOf(url)}，第 $attemptNo 次嘗試）")
return
} catch (e: Exception) {
lastError = "${e.javaClass.simpleName}：${e.message}（${hostOf(url)}）"
log("${label}嘗試 $attemptNo 失敗：$lastError，換下一個")
}
}
throw Exception("${label}下載全部主機都失敗（共 ${attempts.size} 次嘗試），最後錯誤：$lastError。換個網路或稍後再試。")
}

private fun downloadTo(url: String, dest: File, label: String) {
val c = conn(url)
val code = c.responseCode
log("${label}下載：${hostOf(url)} HTTP $code")
if (code == 412) throw Exception("${label}下載被B站擋下（412），換個網路或稍後再試")
if (code !in 200..299) throw Exception("${label}下載 HTTP $code")
val total = c.contentLengthLong
var done = 0L; var lastPct = -1
c.inputStream.use { ins ->
FileOutputStream(dest).use { outs ->
val buf = ByteArray(65536)
while (true) {
val n = ins.read(buf); if (n < 0) break
outs.write(buf, 0, n); done += n
if (total > 0) {
val pct = (done * 100 / total).toInt()
if (pct != lastPct && pct % 10 == 0) { lastPct = pct; setStatus("$label 下載中 $pct%"); log("$label $pct%（${done / 1024}KB/${total / 1024}KB）") }
}
}
}
}
log("$label 下載完成 ${done / 1024} KB")
}


private fun findLocalFiles(bvid: String): List<Pair<String, Uri>> {
val out = mutableListOf<Pair<String, Uri>>()
try {
val proj = arrayOf(MediaStore.Downloads._ID, MediaStore.Downloads.DISPLAY_NAME)
contentResolver.query(MediaStore.Downloads.EXTERNAL_CONTENT_URI, proj,
"${MediaStore.Downloads.DISPLAY_NAME} LIKE ?", arrayOf("%$bvid%"), null)?.use { c ->
while (c.moveToNext()) {
val name = c.getString(1) ?: continue
out.add(name to ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, c.getLong(0)))
}
}
} catch (e: Exception) { log("查本地檔案失敗：${e.message}，照常下載") }
return out
}

private fun readLocalText(uri: Uri): String =
contentResolver.openInputStream(uri)?.bufferedReader()?.readText() ?: throw Exception("讀不到本地文字檔")

private fun saveToDownloads(src: File, name: String, mime: String): String {
var finalName = name
try {
val dot = name.lastIndexOf('.')
val base = if (dot > 0) name.substring(0, dot) else name
val ext = if (dot > 0) name.substring(dot) else ""
var n = 2
while (true) {
var exists = false
contentResolver.query(MediaStore.Downloads.EXTERNAL_CONTENT_URI,
arrayOf(MediaStore.Downloads._ID),
"${MediaStore.Downloads.DISPLAY_NAME} = ?", arrayOf(finalName), null)?.use { exists = it.moveToFirst() }
if (!exists) break
finalName = "${base}_$n$ext"; n++
}
if (finalName != name) log("檔名已存在，不覆寫，改存：$finalName")
} catch (e: Exception) { log("查同名檔失敗：${e.message}，照原檔名存") }
val values = ContentValues().apply {
put(MediaStore.Downloads.DISPLAY_NAME, finalName)
put(MediaStore.Downloads.MIME_TYPE, mime)
put(MediaStore.Downloads.RELATIVE_PATH, "Download/BILI2TXT")
}
val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
?: throw Exception("存檔失敗（MediaStore）")
contentResolver.openOutputStream(uri)!!.use { outs -> src.inputStream().use { it.copyTo(outs)}}
log("已存檔：Downloads/BILI2TXT/$finalName")
return finalName
}

private fun askLocalTranscribe(): Boolean {
val latch = CountDownLatch(1)
var yes = false
runOnUiThread {
android.app.AlertDialog.Builder(this)
.setTitle("這個影片沒有字幕")
.setMessage("這個影片沒有字幕，要改用本地辨識轉文字稿嗎？\n\n會自動下載音訊，缺模型時再讓你選下載或指定模型檔，然後辨識出文字稿。")
.setPositiveButton("開始本地辨識") { _, _ -> yes = true; latch.countDown() }
.setNegativeButton("不要") { _, _ -> yes = false; latch.countDown() }
.setCancelable(false)
.show()
}
latch.await()
return yes
}

private fun ensureModelForFlow() {
val mf = modelFile()
if (mf.exists() && mf.length() > 1000000) {
log("模型已備好：ggml-base.bin（${mf.length() / 1024 / 1024} MB），直接用，不用再選")
return
}
// Lu 2026-12-25: never silent-download the model. Prompt him to choose; remember after.
log("還沒有模型，跳出選擇：下載模型或指定已有模型檔（不會自動下載）")
setStatus("還沒有模型，請選擇下載或指定模型檔", orange = true)
modelChoice = null
val latch = CountDownLatch(1); modelLatch = latch
runOnUiThread {
android.app.AlertDialog.Builder(this)
.setTitle("還沒有轉文字模型")
.setMessage("本地辨識需要 Whisper 模型（約148MB）。下載一次就記住，之後不用再選；手機上已有模型檔也可以直接指定。")
.setPositiveButton("下載模型") { _, _ -> modelChoice = "download"; latch.countDown() }
.setNeutralButton("指定手機上已有的模型檔") { _, _ ->
val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "*/*" }
startActivityForResult(i, REQ_PICK_MODEL_FLOW)
}
.setNegativeButton("取消") { _, _ -> modelChoice = "cancel"; latch.countDown() }
.setCancelable(false)
.show()
}
latch.await()
when (modelChoice) {
"download" -> {
log("你選了下載模型，開始下載（只下載這一次）")
setStatus("下載模型中…")
val tmp = File(getExternalFilesDir(null), "ggml-base.bin.part")
downloadTo(MODEL_URL, tmp, "模型")
if (mf.exists()) mf.delete()
tmp.renameTo(mf)
runOnUiThread { refreshModelStatus() }
log("模型下載完成 ${mf.length() / 1024 / 1024} MB，已記住，之後不用再選")
}
"picked" -> {
if (!mf.exists() || mf.length() <= 1000000) throw Exception("指定的模型檔複製失敗，看記錄")
log("已用你指定的模型檔（${mf.length() / 1024 / 1024} MB），已記住，之後不用再選")
}
else -> throw Exception("你取消了模型選擇，這次不辨識。下次再選模型即可。")
}
}

private fun decodeToWav16k(src: File, wav: File) {
val ex = MediaExtractor()
var codec: MediaCodec? = null
try {
ex.setDataSource(src.absolutePath)
var track = -1; var fmt: MediaFormat? = null
for (i in 0 until ex.trackCount) {
val f = ex.getTrackFormat(i)
if (f.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) { track = i; fmt = f; break }
}
if (track < 0 || fmt == null) throw Exception("檔案裡找不到聲音軌，這支影片可能沒有聲音")
ex.selectTrack(track)
val mime = fmt.getString(MediaFormat.KEY_MIME)!!
val inRate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
val inCh = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
log("解碼音訊：$mime，${inRate}Hz，${inCh}聲道，轉16kHz單聲道")
codec = MediaCodec.createDecoderByType(mime)
codec.configure(fmt, null, null, 0); codec.start()
val out = BufferedOutputStream(FileOutputStream(wav))
// WAV header placeholder, patched at end
out.write(ByteArray(44))
var pcmBytes = 0L
val info = MediaCodec.BufferInfo()
var inputDone = false; var outputDone = false
// linear resample state
var prevSample = 0f; var havePrev = false; var posIn = 0.0
val ratio = inRate.toDouble() / 16000.0
fun emit(v: Float) {
val s16 = (v.coerceIn(-1f, 1f) * 32767f).toInt()
out.write(s16 and 0xff); out.write((s16 shr 8) and 0xff); pcmBytes += 2
}
while (!outputDone) {
if (!inputDone) {
val idx = codec.dequeueInputBuffer(10000)
if (idx >= 0) {
val buf = codec.getInputBuffer(idx)!!
val size = ex.readSampleData(buf, 0)
if (size < 0) {
codec.queueInputBuffer(idx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
inputDone = true
} else {
codec.queueInputBuffer(idx, 0, size, maxOf(0L, ex.sampleTime), 0)
ex.advance()
}
}
}
val outIdx = codec.dequeueOutputBuffer(info, 10000)
if (outIdx >= 0) {
if (info.size > 0) {
val buf = codec.getOutputBuffer(outIdx)!!
buf.position(info.offset); buf.limit(info.offset + info.size)
val bytes = ByteArray(info.size); buf.get(bytes)
val frames = bytes.size / 2 / inCh
for (fr in 0 until frames) {
var sum = 0f
for (ch in 0 until inCh) {
val o = (fr * inCh + ch) * 2
val v = (bytes[o].toInt() and 0xff) or (bytes[o + 1].toInt() shl 8)
sum += v.toShort() / 32768f
}
val sample = sum / inCh
if (!havePrev) { prevSample = sample; havePrev = true; emit(sample); posIn = ratio }
else {
while (posIn < 1.0) {
emit(prevSample + (sample - prevSample) * posIn.toFloat())
posIn += ratio
}
posIn -= 1.0; prevSample = sample
}
}
}
codec.releaseOutputBuffer(outIdx, false)
if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
}
}
out.flush(); out.close()
RandomAccessFile(wav, "rw").use { raf ->
fun wStr(off: Long, t: String) { raf.seek(off); raf.write(t.toByteArray(Charsets.US_ASCII)) }
fun wInt(off: Long, v: Long) { raf.seek(off); for (i in 0..3) raf.write(((v shr (8 * i)) and 0xff).toInt()) }
fun wShort(off: Long, v: Int) { raf.seek(off); raf.write(v and 0xff); raf.write((v shr 8) and 0xff) }
wStr(0, "RIFF"); wInt(4, 36 + pcmBytes); wStr(8, "WAVE"); wStr(12, "fmt ")
wInt(16, 16); wShort(20, 1); wShort(22, 1); wInt(24, 16000); wInt(28, 32000)
wShort(32, 2); wShort(34, 16); wStr(36, "data"); wInt(40, pcmBytes)
}
log("WAV備好：${pcmBytes / 32000} 秒，${wav.length() / 1024} KB")
} finally {
try { codec?.stop() } catch (e: Exception) { }
try { codec?.release() } catch (e: Exception) { }
ex.release()
}
}

private fun transcribeAudio(audioFile: File, title: String, safeTitle: String, stamp: String, origUrl: String, bvid: String, savedMediaName: String?) {
val mf = modelFile()
log("開始本地辨識：模型 ggml-base.bin（${mf.length() / 1024 / 1024} MB），語言中文")
setStatus("解碼音訊中…")
val wav = File(cacheDir, "audio16k.wav")
decodeToWav16k(audioFile, wav)
setStatus("本地辨識中…（影片越長越久，請等）")
log("載入模型中…")
val jni = Class.forName("dev.ffmpegkit.whisper.WhisperJNI")
val jniInst = jni.getField("INSTANCE").get(null)
val handle = jni.getMethod("nativeLoadModel", String::class.java).invoke(jniInst, mf.absolutePath) as Long
if (handle == 0L) { wav.delete(); throw Exception("模型載入失敗，模型檔可能壞了或不是ggml格式") }
try {
val threads = minOf(4, maxOf(1, Runtime.getRuntime().availableProcessors() - 1))
val audioSecs = maxOf(1L, (wav.length() - 44) / 32000)
val prefs = getSharedPreferences("bili2txt", MODE_PRIVATE)
val speed = prefs.getFloat("whisper_speed", 1.0f).toDouble().coerceIn(0.1, 20.0)
val estTotalSecs = maxOf(1.0, audioSecs / speed)
log("辨識中，用 $threads 執行緒…音訊 $audioSecs 秒，預估約 ${estTotalSecs.toInt()} 秒（依上次辨識速度估算）")
val t0 = System.currentTimeMillis()
val progressDone = java.util.concurrent.atomic.AtomicBoolean(false)
val progressThread = Thread {
while (!progressDone.get()) {
val elapsed = (System.currentTimeMillis() - t0) / 1000.0
val pct = minOf(95, (elapsed / estTotalSecs * 100).toInt())
val remain = maxOf(0, (estTotalSecs - elapsed).toInt())
val remainText = if (remain >= 60) "約 ${remain / 60} 分鐘" else "不到 1 分鐘"
if (elapsed < estTotalSecs) setStatus("本地辨識中…預估 $pct%，還要$remainText（已跑 ${elapsed.toInt()} 秒）")
else setStatus("本地辨識中…預估 95%，比預估久一點，請再等（已跑 ${elapsed.toInt()} 秒）")
try { Thread.sleep(1000) } catch (e: InterruptedException) { break }
}
}
progressThread.isDaemon = true; progressThread.start()
val jsonStr = try {
jni.getMethod("nativeTranscribe", Long::class.javaPrimitiveType, String::class.java, String::class.java, Boolean::class.javaPrimitiveType, Int::class.javaPrimitiveType).invoke(jniInst, handle, wav.absolutePath, "zh", false, threads) as String
} finally { progressDone.set(true); progressThread.interrupt() }
val secs = (System.currentTimeMillis() - t0) / 1000
if (secs > 0) prefs.edit().putFloat("whisper_speed", (audioSecs.toDouble() / secs).toFloat()).apply()
setStatus("本地辨識完成（100%），用了 $secs 秒")
log("辨識完成，用了 $secs 秒")
val obj = JSONObject(jsonStr)
if (obj.has("error")) throw Exception("辨識引擎錯誤：${obj.optString("error")}")
val segs = obj.optJSONArray("segments")
val sb = StringBuilder()
sb.append(title).append("\n").append(origUrl).append("\n（本地辨識，Whisper base模型）\n\n")
if (segs != null && segs.length() > 0) {
for (i in 0 until segs.length()) {
val seg = segs.getJSONObject(i)
val startMs = seg.optLong("startMs")
val mm = (startMs / 60000).toInt(); val ss = ((startMs / 1000) % 60).toInt()
val t = seg.optString("text").trim()
if (t.isNotEmpty()) sb.append(String.format(Locale.TAIWAN, "[%02d:%02d] ", mm, ss)).append(t).append("\n")
}
} else {
sb.append(obj.optString("text").trim()).append("\n")
}
val txt = sb.toString()
val tmp = File(cacheDir, "transcript.txt"); tmp.writeText(txt)
saveToDownloads(tmp, "$safeTitle-$bvid-文字稿-$stamp.txt", "text/plain")
val mediaDisplay = when {
savedMediaName == null -> "Downloads/BILI2TXT/$safeTitle-$bvid-音訊-$stamp.m4a"
savedMediaName.contains("：") || savedMediaName.contains("/") -> savedMediaName
else -> "Downloads/BILI2TXT/$savedMediaName"
}
runOnUiThread { result.text = txt + "\n（對照檔案：$mediaDisplay，可開來看文字對不對）" }
log("文字稿已顯示在結果區，可按複製結果文字")
} finally {
try { val j = Class.forName("dev.ffmpegkit.whisper.WhisperJNI"); j.getMethod("nativeReleaseModel", Long::class.javaPrimitiveType).invoke(j.getField("INSTANCE").get(null), handle) } catch (e: Exception) { }
wav.delete()
}
}

// ===== V12 Threads / X(Twitter)，V15 Threads share 短連結展開 =====
// Threads: 公開貼文 GraphQL（BarcelonaPostPageDirectQuery），先拿匿名 csrftoken，不用登入；
// doc_id/relay 變數會隨 Threads 前端更新而變，失效時退回抓公開頁 og:video。
// X: syndication 公開 JSON（embed 用）為主，fxtwitter/vxtwitter/og:video 為備援，不用登入。
// 私密/受限/登入牆貼文抓不到，會在記錄寫明原因。

private fun socialConn(url: String, ua: String = UA, referer: String? = null, cookie: String = ""): HttpURLConnection {
val c = URL(url).openConnection() as HttpURLConnection
c.setRequestProperty("User-Agent", ua)
c.setRequestProperty("Accept-Language", "zh-TW,zh;q=0.9,en;q=0.8")
if (url.contains("threads.com") || url.contains("threads.net")) {
c.setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,*/*;q=0.8")
c.setRequestProperty("Cache-Control", "no-cache")
c.setRequestProperty("Pragma", "no-cache")
c.setRequestProperty("Upgrade-Insecure-Requests", "1")
c.setRequestProperty("Sec-Fetch-Dest", "document")
c.setRequestProperty("Sec-Fetch-Mode", "navigate")
c.setRequestProperty("Sec-Fetch-Site", if (referer.isNullOrEmpty()) "none" else "same-origin")
c.setRequestProperty("Sec-Fetch-User", "?1")
if (ua.contains("Windows")) {
c.setRequestProperty("sec-ch-ua", "\"Google Chrome\";v=\"131\", \"Chromium\";v=\"131\", \"Not_A Brand\";v=\"24\"")
c.setRequestProperty("sec-ch-ua-mobile", "?0")
c.setRequestProperty("sec-ch-ua-platform", "\"Windows\"")
} else if (ua.contains("Android")) {
c.setRequestProperty("sec-ch-ua", "\"Google Chrome\";v=\"131\", \"Chromium\";v=\"131\", \"Not_A Brand\";v=\"24\"")
c.setRequestProperty("sec-ch-ua-mobile", "?1")
c.setRequestProperty("sec-ch-ua-platform", "\"Android\"")
}
}
if (referer != null) c.setRequestProperty("Referer", referer)
if (cookie.isNotEmpty()) c.setRequestProperty("Cookie", cookie)
c.connectTimeout = 20000; c.readTimeout = 60000
return c
}

private fun fetchTextSocial(url: String, label: String, ua: String = UA, referer: String? = null): String {
val c = socialConn(url, ua, referer)
val code = c.responseCode
log("$label HTTP $code（${hostOf(url)}）")
val stream = if (code in 200..299) c.inputStream else c.errorStream
val body = stream?.bufferedReader()?.readText() ?: ""
if (code !in 200..299) throw Exception("$label HTTP $code：${body.take(160)}")
return body
}

private fun downloadSocial(url: String, dest: File, label: String, referer: String) {
var current = url
for (hop in 0 until 6) {
val c = socialConn(current, UA, referer)
c.instanceFollowRedirects = false
val code = c.responseCode
log("$label 下載：${hostOf(current)} HTTP $code")
if (code in 301..308) {
val loc = c.getHeaderField("Location") ?: throw Exception("$label 下載跳轉沒有位址")
current = if (loc.startsWith("http")) loc else URL(URL(current), loc).toString()
c.disconnect()
continue
}
if (code !in 200..299) throw Exception("$label 下載 HTTP $code，換個網路或稍後再試")
val total = c.contentLengthLong
var done = 0L; var lastPct = -1
c.inputStream.use { ins ->
FileOutputStream(dest).use { outs ->
val buf = ByteArray(65536)
while (true) {
val n = ins.read(buf); if (n < 0) break
outs.write(buf, 0, n); done += n
if (total > 0) {
val pct = (done * 100 / total).toInt()
if (pct != lastPct && pct % 10 == 0) { lastPct = pct; setStatus("$label 下載中 $pct%"); log("$label $pct%（${done / 1024}KB/${total / 1024}KB）") }
}
}
}
}
if (done == 0L) throw Exception("$label 下載到0位元組")
log("$label 下載完成 ${done / 1024} KB")
return
}
throw Exception("$label 下載跳轉太多次")
}

private fun htmlUnescape(t: String): String = t
.replace("&amp;", "&").replace("&#064;", "@").replace("&quot;", "\"")
.replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">")

private fun ogField(html: String, prop: String): String? {
val m = Regex("""property="$prop"\s+content="([^"]+)"""").find(html)
?: Regex("""content="([^"]+)"\s+property="$prop"""").find(html)
?: Regex("""name="$prop"\s+content="([^"]+)"""").find(html)
return m?.groupValues?.get(1)?.let { htmlUnescape(it) }?.ifEmpty { null }
}

// Threads/X 共用流程：沒有字幕軌，勾轉文字稿就自動下載影片抽音訊本地辨識，
// 下載影片/音訊存 Downloads/BILI2TXT/，本地已有同ID檔案就重用不重抓。
private fun workSocialVideo(platform: String, id: String, title: String, videoUrls: List<String>,
origUrl: String, optSub: Boolean, optVideo: Boolean, optAudio: Boolean, optTrans: Boolean, referer: String) {
log("$platform 標題：$title")
log("$platform 找到影片 ${videoUrls.size} 支")
val safeTitle = title.replace(Regex("""[\\/:*?"<>|]"""), "_").take(60).ifEmpty { platform + "影片" }
val stamp = SimpleDateFormat("yyyyMMddHHmm", Locale.TAIWAN).format(Date())
val localFiles = findLocalFiles(id)
if (localFiles.isNotEmpty()) log("本地已有這支影片的檔案：" + localFiles.joinToString("、") { it.first })
val localTranscript = localFiles.firstOrNull { it.first.contains("文字稿") && it.first.endsWith(".txt") }
val localAudio = localFiles.firstOrNull { it.first.contains("音訊") && (it.first.endsWith(".m4a") || it.first.endsWith(".mp3") || it.first.endsWith(".mp4")) }
val localVideo = localFiles.firstOrNull { it.first.contains("影片有聲") && it.first.endsWith(".mp4") }
var savedMediaName: String? = localVideo?.first ?: localAudio?.first
var subFound = false
var wantTrans = optTrans
if ((optSub || optTrans) && localTranscript != null) {
log("重用本地文字稿，不下載不辨識：Downloads/BILI2TXT/${localTranscript.first}")
val txt = readLocalText(localTranscript.second)
runOnUiThread { result.text = txt + "\n（重用本地文字稿：${localTranscript.first}）" }
subFound = true
} else if (optSub || optTrans) {
log("$platform 沒有字幕軌可抓。")
if (optTrans) {
log("這個影片沒有字幕，改用本地辨識")
setStatus("這個影片沒有字幕，改用本地辨識", orange = true)
}
if (optSub && !optTrans) {
log("只抓字幕：$platform 沒有字幕，跳出詢問要不要改用本地辨識")
setStatus("這個影片沒有字幕，要改用本地辨識轉文字稿嗎？", orange = true)
if (askLocalTranscribe()) {
wantTrans = true
log("你選了開始本地辨識，繼續自動流程：下載影片、抽音訊、模型、辨識")
setStatus("這個影片沒有字幕，改用本地辨識", orange = true)
} else {
log("你選了不要本地辨識，這次不轉文字稿")
runOnUiThread { result.text = "$platform 影片沒有字幕軌。你選了不要本地辨識，所以沒有文字稿。下次勾「轉文字稿」會自動本地辨識。" }
}
}
}
val needTranscribe = wantTrans && !subFound
val needVideoDl = optVideo && localVideo == null
if (optVideo && localVideo != null) log("重用本地影片檔，不重新下載：Downloads/BILI2TXT/${localVideo.first}")
if (optAudio && localAudio != null) log("重用本地音訊檔，不重新下載：Downloads/BILI2TXT/${localAudio.first}")
val needMp4 = needVideoDl || (optAudio && localAudio == null && localVideo == null) ||
(needTranscribe && localAudio == null && localVideo == null)
var mp4Tmp: File? = null
if (needMp4) {
val urlsToDl = if (needVideoDl) videoUrls else videoUrls.take(1)
for ((idx, vurl) in urlsToDl.withIndex()) {
val tmp = File(cacheDir, "social-$idx.mp4")
downloadSocial(vurl, tmp, "$platform 影片${if (urlsToDl.size > 1) "${idx + 1}/${urlsToDl.size}" else ""}", referer)
if (idx == 0) mp4Tmp = tmp
if (needVideoDl) {
val suffix = if (videoUrls.size > 1) "-${idx + 1}" else ""
savedMediaName = saveToDownloads(tmp, "$safeTitle-$id-影片有聲$suffix-$stamp.mp4", "video/mp4")
log("$platform 影片已存檔")
if (idx > 0) tmp.delete()
}
}
}
var audioFile: File? = null
if (optAudio && localAudio == null) {
val srcFile = mp4Tmp ?: localVideo?.let { lv ->
val t = File(cacheDir, "social-local.mp4")
contentResolver.openInputStream(lv.second)?.use { inp -> t.outputStream().use { inp.copyTo(it) } }
?: throw Exception("讀不到本地影片 ${lv.first}")
log("從本地影片抽音訊，不重新下載：Downloads/BILI2TXT/${lv.first}")
t
}
if (srcFile != null) {
val m4a = File(cacheDir, "social-audio.m4a")
try {
extractAudioTrack(srcFile, m4a)
val savedAudio = saveToDownloads(m4a, "$safeTitle-$id-音訊-$stamp.m4a", "audio/mp4")
log("音訊檔已保留在 Downloads/BILI2TXT/$savedAudio，辨識完不會刪除")
if (savedMediaName == null) savedMediaName = savedAudio
audioFile = m4a
} catch (e: Exception) {
log("抽音訊失敗：${e.message}。改把影片檔當音訊存，聲音在裡面。")
val savedAudio = saveToDownloads(srcFile, "$safeTitle-$id-音訊-$stamp.mp4", "video/mp4")
if (savedMediaName == null) savedMediaName = savedAudio
audioFile = srcFile
}
}
}
if (needTranscribe && audioFile == null) {
audioFile = when {
localAudio != null -> {
log("重用本地音訊辨識，不重新下載：Downloads/BILI2TXT/${localAudio.first}")
val t = File(cacheDir, "social-audio.m4a")
contentResolver.openInputStream(localAudio.second)?.use { inp -> t.outputStream().use { inp.copyTo(it) } }
?: throw Exception("讀不到本地音訊 ${localAudio.first}")
savedMediaName = localAudio.first
t
}
mp4Tmp != null -> mp4Tmp
localVideo != null -> {
log("重用本地影片辨識，不重新下載：Downloads/BILI2TXT/${localVideo.first}")
val t = File(cacheDir, "social-local.mp4")
contentResolver.openInputStream(localVideo.second)?.use { inp -> t.outputStream().use { inp.copyTo(it) } }
?: throw Exception("讀不到本地影片 ${localVideo.first}")
savedMediaName = localVideo.first
t
}
else -> null
}
}
if (needTranscribe) {
if (audioFile == null) throw Exception("影片沒有下載成功，無法辨識")
ensureModelForFlow()
transcribeAudio(audioFile, title, safeTitle, stamp, origUrl, id, savedMediaName)
}
mp4Tmp?.delete()
if (audioFile != null && audioFile != mp4Tmp) audioFile.delete()
setStatus("完成"); log("全部完成")
}

private fun collectThreadsVideos(post: JSONObject, out: MutableList<String>) {
val vv = post.optJSONArray("video_versions")
if (vv != null && vv.length() > 0) {
val u = vv.optJSONObject(0)?.optString("url") ?: ""
if (u.isNotEmpty() && u !in out) out.add(u)
}
val carousel = post.optJSONArray("carousel_media")
if (carousel != null) {
for (i in 0 until carousel.length()) carousel.optJSONObject(i)?.let { collectThreadsVideos(it, out) }
}
post.optJSONObject("linked_inline_media")?.let { collectThreadsVideos(it, out) }
}

// V15: threads.com/share/<token> 是分享短連結，本身沒有貼文代碼。
// 手動跟跳轉（保留 cookie、相對位址、登入牆 next= 參數），200 時再從
// canonical / og:url / meta refresh / 內嵌貼文連結找貼文頁，並記錄展開後網址。
private fun threadsPostCodeIn(t: String): String? =
Regex("""threads\.(?:net|com)/(?:@[^/\s"'<>]+/)?(?:post|t)/([A-Za-z0-9_-]+)""").find(t)?.groupValues?.get(1)
?: Regex("""(?:^|[/"'])(?:@[^/\s"'<>]+/)?(?:post|t)/([A-Za-z0-9_-]{6,})(?:[/?"'\s<>]|$)""").find(t)?.groupValues?.get(1)


// V15: share 頁常回登入殼頁面（無 og 標籤）。擴大解析：跳脫還原、
// \"code\" 形式、pk/post_id/media_id 數字 ID（可直接走 GraphQL）、
// username+code、video_versions 與 CDN mp4。只在找到時覆蓋舊結果（多路嘗試合併）。
private fun parseThreadsShareHtml(body: String) {
val norm = body.replace("\\/", "/").replace("\\u002F", "/").replace("\\u002f", "/")
.replace("\\u0040", "@").replace("&quot;", "\"").replace("\\\"", "\"")
val code = threadsPostCodeIn(norm)
?: Regex("""["'](?:code|shortcode)["']\s*:\s*["']([A-Za-z0-9_-]{6,})["']""").find(norm)?.groupValues?.get(1)
if (code != null && threadsShareCode == null) threadsShareCode = code
val pk = Regex("""["'](?:pk|post_id|media_id)["']\s*:\s*["']?([0-9]{10,})""").find(norm)?.groupValues?.get(1)
?: Regex("""["']id["']\s*:\s*["']([0-9]{10,})_[0-9]+["']""").find(norm)?.groupValues?.get(1)
if (pk != null && threadsSharePk == null) threadsSharePk = pk
val title = ogField(body, "og:description")?.take(60) ?: ogField(body, "og:title")?.take(60)
?: Regex("""["']text["']\s*:\s*["']((?:[^"'\\]|\\.){4,80})["']""").find(norm)?.groupValues?.get(1)?.let { unescapeJsonStr(it).take(60) }
if (title != null && threadsShareTitle == null) threadsShareTitle = title
val found = mutableListOf<String>()
ogField(body, "og:video")?.let { found.add(it) }
ogField(body, "og:video:secure_url")?.let { if (it !in found) found.add(it) }
for (m in Regex("""video_versions["']?\s*:\s*\[\{[^]]*?["']url["']\s*:\s*["']((?:[^"'\\]|\\.)*)["']""").findAll(norm)) {
val u = unescapeJsonStr(m.groupValues[1]); if (u.isNotEmpty() && u !in found) found.add(u)
}
if (found.isEmpty()) for (m in Regex("""["']url["']\s*:\s*["']((?:[^"'\\]|\\.)*?\.mp4(?:[^"'\\]|\\.)*)["']""").findAll(norm)) {
val u = unescapeJsonStr(m.groupValues[1]); if (u.contains("cdn") && u !in found) found.add(u)
}
for (u in found) if (u !in threadsShareVideos) threadsShareVideos.add(u)
val loginWall = body.contains("/login") || body.contains("登入") || body.contains("Log in")
log("Threads分享頁面解析：貼文代碼=${threadsShareCode ?: "沒找到"}，pk=${threadsSharePk ?: "沒找到"}，影片=${threadsShareVideos.size} 支，標題=${threadsShareTitle ?: "無"}，登入牆跡象=${if (loginWall) "有" else "無"}")
}

private val ANDROID_UA = "Mozilla/5.0 (Linux; Android 17; Pixel 9) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.6778.135 Mobile Safari/537.36"

// V15: 先暖 cookie（首頁拿 csrftoken/mid 等匿名 cookie），再帶 cookie+瀏覽器標頭抓 share。
// 一路沒找到就換 UA / 換 threads.net 域再試，最多三路；找到代碼/pk/影片就停。
private fun expandThreadsUrl(startUrl: String): String {
threadsShareVideos = mutableListOf(); threadsShareTitle = null; threadsShareCode = null; threadsSharePk = null
val attempts = listOf(
Triple("桌機Chrome+暖cookie", UA, startUrl),
Triple("安卓Chrome+threads.net", ANDROID_UA, startUrl.replace("www.threads.com", "www.threads.net").replace("threads.com", "threads.net")),
Triple("iPhone Safari", MOBILE_UA, startUrl)
)
var lastUrl = startUrl
for ((ai, attempt) in attempts.withIndex()) {
val (label, ua, attemptUrl) = attempt
val jar = mutableMapOf<String, String>()
try {
val home = socialConn("https://www.threads.com/", ua)
home.instanceFollowRedirects = false
val hc = home.responseCode
collectCookies(home, jar)
try { home.inputStream?.close() } catch (e: Exception) { }
home.disconnect()
log("Threads暖cookie（$label）：首頁 HTTP $hc，cookie：${jar.keys.joinToString("、").ifEmpty { "無" }}（值不寫入記錄）")
} catch (e: Exception) { log("Threads暖cookie失敗（$label）：${e.message}，繼續直接抓分享連結") }
var current = attemptUrl
for (hop in 0 until 8) {
val cookie = jar.entries.joinToString("; ") { "${it.key}=${it.value}" }
val c = socialConn(current, ua, "https://www.threads.com/", cookie)
c.instanceFollowRedirects = false
val http = c.responseCode
collectCookies(c, jar)
log("Threads展開（$label）跳轉 $hop：HTTP $http $current")
if (http in 301..308) {
val loc = c.getHeaderField("Location")
c.disconnect()
if (loc.isNullOrEmpty()) { log("Threads展開：跳轉沒有 Location，停在 $current"); break }
var next = if (loc.startsWith("http")) loc else URL(URL(current), loc).toString()
try {
val q = URL(next).query ?: ""
for (part in q.split("&")) {
val kv = part.split("=", limit = 2)
if (kv.size == 2 && (kv[0] == "next" || kv[0] == "redirect_uri" || kv[0] == "url")) {
val decoded = java.net.URLDecoder.decode(kv[1], "UTF-8")
if (threadsPostCodeIn(decoded) != null) {
next = if (decoded.startsWith("http")) decoded else URL(URL(next), decoded).toString()
log("Threads展開：從跳轉參數取得貼文頁 $next")
}
}
}
} catch (e: Exception) { }
current = next
log("Threads展開後網址：$current")
if (threadsPostCodeIn(current) != null) { threadsCookieJar = jar; return current }
continue
}
val body = try {
(if (http in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { r ->
val buf = CharArray(65536); val sb = StringBuilder()
while (sb.length < 3000000) { val n = r.read(buf); if (n < 0) break; sb.append(buf, 0, n) }
sb.toString()
} ?: ""
} catch (e: Exception) { "" }
c.disconnect()
log("Threads展開最終網址：$current（HTTP $http，頁面 ${body.length / 1024} KB）")
if (body.isNotEmpty()) parseThreadsShareHtml(body)
threadsShareCode?.let { log("Threads分享頁面找到貼文代碼：$it"); threadsCookieJar = jar; return "https://www.threads.com/t/$it" }
if (threadsSharePk != null || threadsShareVideos.isNotEmpty()) { threadsCookieJar = jar; return current }
if (threadsPostCodeIn(current) != null) { threadsCookieJar = jar; return current }
val candidates = mutableListOf<String>()
ogField(body, "og:url")?.let { candidates.add(it) }
Regex("""rel="canonical"[^>]*href="([^"]+)"""").find(body)?.groupValues?.get(1)?.let { candidates.add(htmlUnescape(it)) }
Regex("""href="([^"]+)"[^>]*rel="canonical"""").find(body)?.groupValues?.get(1)?.let { candidates.add(htmlUnescape(it)) }
Regex("""http-equiv="refresh"[^>]*content="[^"]*?url=([^"]+)"""", RegexOption.IGNORE_CASE).find(body)?.groupValues?.get(1)?.let { candidates.add(htmlUnescape(it)) }
for (m in Regex("""https?://(?:www\.)?threads\.(?:net|com)/[^\s"'<>\\]+""").findAll(body.replace("\\/", "/"))) candidates.add(htmlUnescape(m.value))
var hit: String? = null
for (cand in candidates) {
val abs = if (cand.startsWith("http")) cand else try { URL(URL(current), cand).toString() } catch (e: Exception) { cand }
if (threadsPostCodeIn(abs) != null) { hit = abs; break }
}
if (hit != null) { log("Threads展開後網址：$hit"); threadsCookieJar = jar; return hit }
break
}
lastUrl = current
threadsCookieJar = jar
if (threadsShareCode != null || threadsSharePk != null || threadsShareVideos.isNotEmpty()) break
if (ai < attempts.size - 1) log("Threads這一路（$label）沒找到代碼/pk/影片，換下一路試")
}
log("Threads展開後網址：$lastUrl")
return lastUrl
}

private fun workThreads(text: String, url: String, optSub: Boolean, optVideo: Boolean, optAudio: Boolean, optTrans: Boolean) {
setStatus("解析Threads連結中…")
var expandedUrl = url
var code = threadsPostCodeIn(url) ?: threadsPostCodeIn(text)
if (code == null || url.contains("/share/")) {
log("Threads分享短連結，先展開：$url")
expandedUrl = expandThreadsUrl(url)
log("Threads展開後網址：$expandedUrl")
code = threadsPostCodeIn(expandedUrl) ?: threadsShareCode ?: code
}
val shareToken = Regex("""/share/([A-Za-z0-9_-]+)""").find(url)?.groupValues?.get(1)
val postCode = code ?: if ((threadsShareVideos.isNotEmpty() || threadsSharePk != null) && shareToken != null) { log("Threads分享頁面找到${if (threadsSharePk != null) "pk=${threadsSharePk}" else "影片"}，用分享代碼 $shareToken 當編號"); shareToken } else throw Exception("找不到Threads貼文代碼，展開後網址：$expandedUrl，分享頁面影片=${threadsShareVideos.size} 支，pk=${threadsSharePk ?: "沒找到"}，這個連結可能不是貼文頁或需要登入。把記錄複製貼給木木看。")
log("Threads貼文代碼：$postCode")
var title: String? = threadsShareTitle
var videoUrls = threadsShareVideos.toMutableList()
if (videoUrls.isNotEmpty()) log("Threads分享頁面影片直接使用 ${videoUrls.size} 支，不走GraphQL")
// 主路：GraphQL 公開貼文（分享頁已找到影片就跳過）
if (videoUrls.isEmpty()) try {
val jar = threadsCookieJar.toMutableMap()
val home = socialConn("https://www.threads.com/", UA, null, jar.entries.joinToString("; ") { "${it.key}=${it.value}" })
val hcode = home.responseCode
collectCookies(home, jar)
try { home.inputStream?.close() } catch (e: Exception) { }
home.disconnect()
log("Threads首頁 HTTP $hcode，匿名cookie：${jar.keys.joinToString("、")}（值不寫入記錄）")
val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
var pk = threadsSharePk?.toLongOrNull() ?: 0L
if (pk == 0L) for (ch in postCode) {
val v = alphabet.indexOf(ch)
if (v < 0) throw Exception("Threads貼文代碼有看不懂的字元：$ch")
pk = pk * 64 + v
}
log("Threads GraphQL postID=$pk（${if (threadsSharePk != null) "分享頁pk" else "代碼換算"}）")
val providers = listOf("BarcelonaHasPermalinkIndentation","BarcelonaIsLoggedIn","BarcelonaHasPostAuthorNotifControls","BarcelonaShouldShowFediverseM1Features","BarcelonaHasPermalinkPodcastCard","BarcelonaHasDearAlgoConsumption","BarcelonaHasEventBadge","BarcelonaGenAIRepliesEnabled","BarcelonaIsSearchDiscoveryEnabled","BarcelonaHasCommunities","BarcelonaHasGameScoreShare","BarcelonaHasPublicViewCountCard","BarcelonaHasCommunityEntityCard","BarcelonaHasScorecardCommunity","BarcelonaHasSportTeamAllegianceCard","BarcelonaHasMusic","BarcelonaHasNewspaperLinkStyle","BarcelonaHasMessaging","BarcelonaHasPodcastTextFragments","BarcelonaShouldFulfillLightboxQuery","BarcelonaHasViewerReplied","BarcelonaHasPrivateRepliesDeprecation","BarcelonaHasGhostPostEmojiActivation","BarcelonaOptionalCookiesEnabled","BarcelonaHasDearAlgoWebProduction","BarcelonaHasWebFavicons","BarcelonaIsCrawler","BarcelonaHasCommunityTopContributors","BarcelonaCanSeeSponsoredContent","BarcelonaShouldShowFediverseM075Features","BarcelonaIsInternalUser")
val variables = JSONObject()
variables.put("postID", pk.toString())
for (name in providers) variables.put("__relay_internal__pv__${name}relayprovider", false)
val body = "variables=" + URLEncoder.encode(variables.toString(), "UTF-8") +
"&doc_id=27419285281047858&server_timestamps=true"
val c = socialConn("https://www.threads.com/graphql/query", UA, "https://www.threads.com/",
jar.entries.joinToString("; ") { "${it.key}=${it.value}" })
c.requestMethod = "POST"
c.doOutput = true
c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
c.setRequestProperty("X-IG-App-ID", "238260118697367")
c.setRequestProperty("Accept", "*/*")
c.setRequestProperty("Origin", "https://www.threads.com")
c.setRequestProperty("Sec-Fetch-Dest", "empty")
c.setRequestProperty("Sec-Fetch-Mode", "cors")
c.setRequestProperty("Sec-Fetch-Site", "same-origin")
jar["csrftoken"]?.let { c.setRequestProperty("x-csrftoken", it) }
c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
val gcode = c.responseCode
val gbody = (if (gcode in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.readText() ?: ""
log("Threads GraphQL HTTP $gcode，${gbody.length / 1024} KB")
if (gcode !in 200..299) throw Exception("Threads GraphQL HTTP $gcode")
val payload = JSONObject(gbody)
val edges = payload.optJSONObject("data")?.optJSONObject("data")?.optJSONArray("edges")
var post: JSONObject? = null
var fallback: JSONObject? = null
if (edges != null) {
for (i in 0 until edges.length()) {
val items = edges.optJSONObject(i)?.optJSONObject("node")?.optJSONArray("thread_items") ?: continue
for (j in 0 until items.length()) {
val p = items.optJSONObject(j)?.optJSONObject("post") ?: continue
if (fallback == null) fallback = p
if (p.optString("code") == postCode || (threadsSharePk != null && p.optString("pk") == threadsSharePk)) post = p
}
}
}
val found = post ?: fallback ?: throw Exception("GraphQL沒有回這篇貼文，可能私密或登入牆")
val caption = found.optJSONObject("caption")?.optString("text") ?: ""
val username = found.optJSONObject("user")?.optString("username") ?: ""
title = caption.lineSequence().firstOrNull { it.isNotBlank() }?.take(60)
?: if (username.isNotEmpty()) "@$username 的Threads影片" else "Threads影片"
collectThreadsVideos(found, videoUrls)
log("GraphQL解析完成：作者 @$username，影片 ${videoUrls.size} 支")
} catch (e: Exception) {
log("Threads GraphQL解析失敗：${e.message}，改抓公開頁")
}
// 備援：公開頁 og:video / 內嵌 video_versions
if (videoUrls.isEmpty()) {
try {
val pageUrl = "https://www.threads.com/t/$postCode"
val html = fetchTextSocial(pageUrl, "Threads公開頁", MOBILE_UA, "https://www.threads.com/")
log("公開頁 ${html.length / 1024} KB")
if (title == null) title = ogField(html, "og:description")?.take(60) ?: ogField(html, "og:title")?.take(60)
ogField(html, "og:video")?.let { if (it !in videoUrls) videoUrls.add(it) }
ogField(html, "og:video:secure_url")?.let { if (it !in videoUrls) videoUrls.add(it) }
for (m in Regex(""""video_versions":\[\{"[^}]*?"url":"((?:[^"\\]|\\.)*)"""").findAll(html)) {
val u = unescapeJsonStr(m.groupValues[1])
if (u.isNotEmpty() && u !in videoUrls) videoUrls.add(u)
}
log("公開頁找到影片 ${videoUrls.size} 支")
} catch (e: Exception) {
log("Threads公開頁解析失敗：${e.message}")
}
}
if (videoUrls.isEmpty()) throw Exception("找不到Threads影片位址。可能是圖文貼文、私密/受限貼文，或Threads改版了。把記錄複製貼給木木看。")
workSocialVideo("Threads", postCode, title ?: "Threads影片", videoUrls, expandedUrl,
optSub, optVideo, optAudio, optTrans, "https://www.threads.com/")
}

private fun xSyndicationToken(id: String): String {
val n = (id.toDouble() / 1e15) * Math.PI
val digits = "0123456789abcdefghijklmnopqrstuvwxyz"
var whole = n.toLong()
var frac = n - whole
var s = ""
if (whole == 0L) s = "0"
while (whole > 0) { s = digits[(whole % 36).toInt()] + s; whole /= 36 }
s += "."
repeat(16) {
frac *= 36
val d = frac.toInt().coerceIn(0, 35)
s += digits[d]
frac -= d
}
return s.replace(Regex("""0+|\."""), "")
}

private fun collectXVariants(node: Any?, out: MutableList<Pair<Int, String>>) {
when (node) {
is JSONObject -> {
val variants = node.optJSONArray("variants")
if (variants != null) {
for (i in 0 until variants.length()) {
val v = variants.optJSONObject(i) ?: continue
val u = v.optString("url")
if (u.isNotEmpty() && (v.optString("content_type") == "video/mp4" || u.contains(".mp4"))) {
out.add(v.optInt("bitrate") to u)
}
}
}
val keys = node.keys()
while (keys.hasNext()) collectXVariants(node.opt(keys.next()), out)
}
is org.json.JSONArray -> for (i in 0 until node.length()) collectXVariants(node.opt(i), out)
}
}

private fun workX(text: String, url: String, optSub: Boolean, optVideo: Boolean, optAudio: Boolean, optTrans: Boolean) {
setStatus("解析X連結中…")
var finalUrl = url
if (url.contains("t.co/")) {
finalUrl = resolveRedirect(url)
log("展開後網址：$finalUrl")
}
val id = Regex("""(?:x\.com|twitter\.com)/(?:[^/\s]+/status|i/status)/(\d+)""").find(finalUrl)?.groupValues?.get(1)
?: Regex("""(?:x\.com|twitter\.com)/(?:[^/\s]+/status|i/status)/(\d+)""").find(text)?.groupValues?.get(1)
?: throw Exception("找不到X貼文編號，這個連結可能不是貼文頁")
log("X貼文編號：$id")
var title: String? = null
var videoUrls = mutableListOf<String>()
// 主路：syndication 公開JSON
try {
val api = "https://cdn.syndication.twimg.com/tweet-result?id=$id&lang=en&token=${xSyndicationToken(id)}"
val body = fetchTextSocial(api, "X syndication", UA, "https://platform.twitter.com/")
val obj = JSONObject(body)
if (obj.length() == 0) throw Exception("syndication回空JSON")
val tweetText = obj.optString("text")
val screenName = obj.optJSONObject("user")?.optString("screen_name") ?: ""
title = tweetText.lineSequence().firstOrNull { it.isNotBlank() }?.take(60)
?: if (screenName.isNotEmpty()) "@$screenName 的X影片" else "X影片"
val variants = mutableListOf<Pair<Int, String>>()
collectXVariants(obj, variants)
if (variants.isNotEmpty()) {
videoUrls.add(variants.maxByOrNull { it.first }!!.second)
log("syndication解析完成：作者 @$screenName，影片規格 ${variants.size} 種，選最高位元率")
} else log("syndication沒有影片規格（可能圖文貼文或受限內容）")
} catch (e: Exception) {
log("X syndication解析失敗：${e.message}，改試備援")
}
// 備援1：fxtwitter
if (videoUrls.isEmpty()) {
try {
val body = fetchTextSocial("https://api.fxtwitter.com/status/$id", "fxtwitter", UA, "https://x.com/")
val tweet = JSONObject(body).optJSONObject("tweet") ?: throw Exception("fxtwitter沒有tweet")
if (title == null) title = tweet.optString("text").lineSequence().firstOrNull { it.isNotBlank() }?.take(60)
val media = tweet.optJSONObject("media")
val videos = media?.optJSONArray("videos")
if (videos != null) {
for (i in 0 until videos.length()) {
val u = videos.optJSONObject(i)?.optString("url") ?: ""
if (u.isNotEmpty() && u !in videoUrls) videoUrls.add(u)
}
}
log("fxtwitter找到影片 ${videoUrls.size} 支")
} catch (e: Exception) { log("fxtwitter解析失敗：${e.message}") }
}
// 備援2：vxtwitter
if (videoUrls.isEmpty()) {
try {
val body = fetchTextSocial("https://api.vxtwitter.com/Twitter/status/$id", "vxtwitter", UA, "https://x.com/")
val obj = JSONObject(body)
if (title == null) title = obj.optString("text").lineSequence().firstOrNull { it.isNotBlank() }?.take(60)
val extended = obj.optJSONArray("media_extended")
if (extended != null) {
for (i in 0 until extended.length()) {
val m = extended.optJSONObject(i) ?: continue
val u = m.optString("url")
if (u.isNotEmpty() && (m.optString("type") == "video" || u.contains(".mp4")) && u !in videoUrls) videoUrls.add(u)
}
}
val urls = obj.optJSONArray("mediaURLs")
if (videoUrls.isEmpty() && urls != null) {
for (i in 0 until urls.length()) {
val u = urls.optString(i)
if (u.contains(".mp4") && u !in videoUrls) videoUrls.add(u)
}
}
log("vxtwitter找到影片 ${videoUrls.size} 支")
} catch (e: Exception) { log("vxtwitter解析失敗：${e.message}") }
}
// 備援3：公開頁 og:video
if (videoUrls.isEmpty()) {
try {
val html = fetchTextSocial("https://x.com/i/status/$id", "X公開頁",
"facebookexternalhit/1.1 (+http://www.facebook.com/externalhit_uatext.php)", "https://x.com/")
if (title == null) title = ogField(html, "og:description")?.take(60) ?: ogField(html, "og:title")?.take(60)
ogField(html, "og:video")?.let { if (it !in videoUrls) videoUrls.add(it) }
ogField(html, "og:video:secure_url")?.let { if (it !in videoUrls) videoUrls.add(it) }
ogField(html, "twitter:player:stream")?.let { if (it !in videoUrls) videoUrls.add(it) }
for (m in Regex("""https://video\.twimg\.com/[^"'\s\\]+\.mp4[^"'\s\\]*""").findAll(html)) {
val u = htmlUnescape(m.value)
if (u !in videoUrls) videoUrls.add(u)
}
log("X公開頁找到影片 ${videoUrls.size} 支")
} catch (e: Exception) { log("X公開頁解析失敗：${e.message}") }
}
if (videoUrls.isEmpty()) throw Exception("找不到X影片位址。可能是圖文貼文、私密/受限貼文，或X改版擋下解析。把記錄複製貼給木木看。")
workSocialVideo("X", id, title ?: "X影片", videoUrls, finalUrl,
optSub, optVideo, optAudio, optTrans, "https://x.com/")
}

}
