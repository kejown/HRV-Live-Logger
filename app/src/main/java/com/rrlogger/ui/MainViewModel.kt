package com.rrlogger.ui

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.rrlogger.source.HeartRateManager
import com.rrlogger.source.HeartRateSource
import com.rrlogger.data.AppDatabase
import com.rrlogger.data.Label
import com.rrlogger.data.RrRecord
import com.rrlogger.data.RrRepository
import com.rrlogger.data.Session
import com.rrlogger.export.RrExporter
import com.rrlogger.hrv.HrvAssessment
import com.rrlogger.hrv.HrvBaselineCalculator
import com.rrlogger.hrv.HrvCalculator
import com.rrlogger.hrv.HrvMetrics
import com.rrlogger.hrv.SessionHrvPoint
import com.rrlogger.service.RecordingService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * UI 的唯一读写入口。UI 只读 [uiState]，不碰业务逻辑。
 */
class MainViewModel(app: Application) : AndroidViewModel(app) {

    private val appContext = app.applicationContext
    private val db = AppDatabase.get(appContext)
    private val repo = RrRepository(db.sessionDao(), db.rrRecordDao())
    private val exporter = RrExporter(appContext, repo)

    data class ScreenState(
        val serviceState: RecordingService.UiState = RecordingService.UiState(),
        val availability: HeartRateSource.Availability? = null,
        val sessions: List<Session> = emptyList(),
        val recentRr: List<RrRecord> = emptyList(),
        val exporting: Boolean = false,
        /** 最近一次已结束会话相对个人基线的评估；没有已结束会话时为 null */
        val hrvAssessment: HrvAssessment? = null
    ) {
        val antUsable: Boolean get() = availability?.available == true
        val canStart: Boolean
            get() = StartPolicy.canStart(antUsable, serviceState.recording)
        val canStop: Boolean get() = serviceState.recording
    }

    private val _ui = MutableStateFlow(ScreenState())
    val uiState: StateFlow<ScreenState> = _ui.asStateFlow()

    private val _toasts = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val toasts: SharedFlow<String> = _toasts.asSharedFlow()

    /**
     * 同进程 bound service 的弱引用。
     * 用 WeakReference 而非强引用：ViewModel 生命周期可能长于 Service，
     * 强引用会让 Service 无法被回收（Lint: StaticFieldLeak / context leak）。
     */
    private var serviceRef: java.lang.ref.WeakReference<RecordingService>? = null
    private val service: RecordingService?
        get() = serviceRef?.get()

    private var serviceJob: Job? = null
    private var connected = false

    /** 会话 HRV 结果缓存（已结束会话的 RR 不再变化，可安全缓存）。 */
    private val hrvMetricsCache = java.util.concurrent.ConcurrentHashMap<Long, HrvMetrics>()
    private var assessmentJob: Job? = null
    private var assessmentSignature: String? = null

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val s = (binder as? RecordingService.LocalBinder)?.service() ?: return
            serviceRef = java.lang.ref.WeakReference(s)
            connected = true
            bindServiceFlows(s)
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            connected = false
            serviceRef = null
            serviceJob?.cancel()
        }
    }

    init {
        RecordingService.start(appContext)
        appContext.bindService(
            Intent(appContext, RecordingService::class.java),
            connection,
            Context.BIND_AUTO_CREATE
        )
        // 兜底：如果 bind 回调延迟，直接用进程级单例
        RecordingService.instance?.let {
            serviceRef = java.lang.ref.WeakReference(it)
            connected = true
            bindServiceFlows(it)
        }

        viewModelScope.launch {
            repo.observeSessions().collect { list ->
                _ui.value = _ui.value.copy(sessions = list)
                refreshHrvAssessment(list)
            }
        }
        viewModelScope.launch {
            repo.observeLatestRr(10).collect { list ->
                _ui.value = _ui.value.copy(recentRr = list)
            }
        }
        checkAnt()
    }

    private fun bindServiceFlows(s: RecordingService) {
        serviceJob?.cancel()
        serviceJob = viewModelScope.launch {
            launch {
                s.uiState.collect { st ->
                    _ui.value = _ui.value.copy(serviceState = st)
                }
            }
            launch {
                s.events.collect { e -> _toasts.tryEmit(e.message) }
            }
        }
        // 顺带把 ANT 可用性也拉一次
        _ui.value = _ui.value.copy(
            availability = s.heartRateManager().checkAvailability()
        )
        // 如果打开 App 时权限已经就绪，连接请求会在这里落地。
        tryAutoConnect()
    }

    private var autoConnectRequested = false

    /**
     * 权限就绪后调用：服务可能还没绑定，先挂起；绑定成功或进程级实例可用时自动连接。
     * 连接后即使不开始记录，服务也会把实时心率推给界面（见 RecordingService 的监测协程）。
     */
    fun connectWhenReady() {
        autoConnectRequested = true
        tryAutoConnect()
    }

    private fun tryAutoConnect() {
        if (!autoConnectRequested) return
        val svc = service ?: RecordingService.instance ?: return
        autoConnectRequested = false
        svc.heartRateManager().connect()
    }

    fun checkAnt() {
        val svc = service
        if (svc != null) {
            _ui.value = _ui.value.copy(availability = svc.heartRateManager().checkAvailability())
        } else if (RecordingService.instance != null) {
            _ui.value = _ui.value.copy(
                availability = RecordingService.instance!!.heartRateManager().checkAvailability()
            )
        } else {
            _ui.value = _ui.value.copy(availability = probeAvailability())
        }
    }

    /**
     * 服务尚未建成时的只读探测。
     * 直接构造一个临时 HeartRateManager 问可用性 —— 不连接、不订阅，
     * 只读蓝牙/ANT 环境状态。
     */
    private fun probeAvailability(): HeartRateSource.Availability {
        val probe = HeartRateManager(appContext)
        val kind = _ui.value.serviceState.sourceKind
        val avail = try {
            probe.switchSource(kind)
        } catch (_: Throwable) {
            HeartRateSource.Availability(false, "探测失败", "")
        } finally {
            try {
                probe.release()
            } catch (_: Throwable) {
            }
        }
        return avail
    }

    fun connectSensor() {
        val svc = service ?: RecordingService.instance ?: return
        svc.heartRateManager().checkAvailability()
        svc.heartRateManager().connect()
    }

    /** 切换协议：ANT+ / BLE。 */
    fun switchProtocol(kind: HeartRateSource.SourceKind) {
        val svc = service ?: RecordingService.instance
        if (svc == null) {
            _toasts.tryEmit("服务尚未就绪")
            return
        }
        svc.switchProtocol(kind)
        _ui.value = _ui.value.copy(availability = svc.heartRateManager().checkAvailability())
    }

    fun start(label: String = Label.REST) {
        val svc = service ?: RecordingService.instance
        if (svc == null) {
            _toasts.tryEmit("服务尚未就绪，请稍候")
            return
        }
        svc.startSession(label)
    }

    fun stop() {
        (service ?: RecordingService.instance)?.stopSession()
    }

    fun mark(label: String) {
        (service ?: RecordingService.instance)?.markLabel(label)
    }

    fun exportSession(session: Session) {
        viewModelScope.launch {
            _ui.value = _ui.value.copy(exporting = true)
            val r = exporter.export(session.id, session.label, session.startTime)
            _ui.value = _ui.value.copy(exporting = false)
            _toasts.tryEmit(r.message)
        }
    }

    /** 导出最近一次已结束会话（没有则退化为最近一条）。 */
    fun exportLatestFinished() {
        val target = _ui.value.sessions.firstOrNull { it.endTime != null }
            ?: _ui.value.sessions.firstOrNull()
        if (target == null) {
            _toasts.tryEmit("还没有任何会话")
            return
        }
        exportSession(target)
    }

    /**
     * 读取整段会话的 RR，计算 HRV。
     * 计算在后台线程完成，回调切回主线程；数据只读，不写回记录。
     */
    fun loadSessionHrv(sessionId: Long, onLoaded: (HrvMetrics?) -> Unit) {
        viewModelScope.launch {
            val metrics = metricsFor(sessionId, cache = true)
            onLoaded(metrics)
        }
    }

    /**
     * 读取会话 HRV，并用同标签历史会话生成个人基线评估。
     * 回调在主线程；数据只读，不写回记录。
     */
    fun loadSessionHrvReport(sessionId: Long, onLoaded: (HrvMetrics?, HrvAssessment?) -> Unit) {
        viewModelScope.launch {
            val session = repo.getSession(sessionId)
            val metrics = metricsFor(sessionId, cache = session?.endTime != null)
            val assessment = if (session != null && metrics != null) {
                computeAssessment(session, metrics)
            } else null
            onLoaded(metrics, assessment)
        }
    }

    private suspend fun metricsFor(sessionId: Long, cache: Boolean): HrvMetrics? {
        if (cache) {
            hrvMetricsCache[sessionId]?.let { return it }
        }
        val rr = withContext(Dispatchers.IO) { repo.listRrMs(sessionId) }
        val m = withContext(Dispatchers.Default) { HrvCalculator.compute(rr) }
        if (cache && m != null) hrvMetricsCache[sessionId] = m
        return m
    }

    private suspend fun computeAssessment(
        session: Session,
        metrics: HrvMetrics
    ): HrvAssessment? {
        // 只有同标签的已结束会话才参与基线，避免把运动和静息混在一起
        val candidates = withContext(Dispatchers.IO) {
            repo.listSessions()
                .filter { it.endTime != null && it.id != session.id && it.label == session.label }
                .sortedByDescending { it.startTime }
                .take(HrvBaselineCalculator.BASELINE_WINDOW)
        }
        val history = candidates.mapNotNull { s ->
            val m = metricsFor(s.id, cache = true) ?: return@mapNotNull null
            SessionHrvPoint(s.id, s.label, s.startTime, m)
        }
        val target = SessionHrvPoint(session.id, session.label, session.startTime, metrics)
        return withContext(Dispatchers.Default) {
            HrvBaselineCalculator.assess(target, history)
        }
    }

    /**
     * 最近一次已结束会话的基线评估（主界面提醒用）。
     * 签名只包含已结束会话，避免开始新记录时重复计算。
     */
    private fun refreshHrvAssessment(sessions: List<Session>) {
        val finished = sessions.filter { it.endTime != null }
        val latest = finished.firstOrNull()
        if (latest == null) {
            assessmentSignature = null
            _ui.value = _ui.value.copy(hrvAssessment = null)
            return
        }
        val sig = finished.joinToString("|") { "${it.id}:${it.endTime}:${it.totalBeats}:${it.label}" }
        if (sig == assessmentSignature) return
        assessmentSignature = sig
        assessmentJob?.cancel()
        assessmentJob = viewModelScope.launch {
            val metrics = metricsFor(latest.id, cache = true) ?: return@launch
            val assessment = computeAssessment(latest, metrics)
            _ui.value = _ui.value.copy(hrvAssessment = assessment)
        }
    }

    fun deleteSession(session: Session) {
        viewModelScope.launch {
            repo.deleteSession(session.id)
            _toasts.tryEmit("已删除会话 #${session.id}")
        }
    }

    override fun onCleared() {
        try {
            if (connected) appContext.unbindService(connection)
        } catch (_: Throwable) {
        }
        connected = false
        super.onCleared()
    }
}
