package com.srj.ltdz.core

import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

sealed class WorkerEvent {
    data class Progress(val params: SweepParams, val offset: Int, val samples: List<Sample>) : WorkerEvent()
    data class SweepDone(val sweep: Sweep) : WorkerEvent()
    data class Reading(val value: Int) : WorkerEvent()
    data class Failed(val reason: String) : WorkerEvent()
    data object Stopped : WorkerEvent()
}

sealed class WorkerSource {
    data object Simulator : WorkerSource()
    data class Serial(val id: String, val label: String) : WorkerSource()
}

/**
 * Background thread owning the board so the UI never blocks on USB I/O.
 * Mirrors src/worker.rs: 100-point segments, 30 ms progress batching, 50 ms generator polling,
 * and always turning RF output off before exit.
 */
class Worker(
    private val source: WorkerSource,
    private val openTransport: (WorkerSource) -> ByteTransport,
    private val onEvent: (WorkerEvent) -> Unit,
) {
    private sealed class Command {
        data class Start(val params: SweepParams) : Command()
        data class Generator(val freqHz: Long?) : Command()
        data object Stop : Command()
        data object Quit : Command()
    }

    private sealed class Mode {
        data object Idle : Mode()
        data class Sweeping(val params: SweepParams) : Mode()
        data object Generating : Mode()
    }

    private val commands = LinkedBlockingQueue<Command>()
    @Volatile
    private var closed = false
    private val thread = Thread(::runLoop, "ltdz-worker").apply {
        isDaemon = true
        start()
    }

    fun start(params: SweepParams) {
        if (!closed) commands.offer(Command.Start(params))
    }

    fun generatorOn(freqHz: Long) {
        if (!closed) commands.offer(Command.Generator(freqHz))
    }

    fun generatorOff() {
        if (!closed) commands.offer(Command.Generator(null))
    }

    fun stop() {
        if (!closed) commands.offer(Command.Stop)
    }

    fun close() {
        if (closed) return
        closed = true
        commands.offer(Command.Quit)
        try {
            thread.join(1500)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    private fun runLoop() {
        var board: Board? = null
        var mode: Mode = Mode.Idle
        var stash: Command? = null
        val pauseMs = if (source is WorkerSource.Simulator) 150L else 0L

        try {
            while (true) {
                val cmd = when {
                    stash != null -> stash.also { stash = null }
                    mode is Mode.Idle -> commands.poll(500, TimeUnit.MILLISECONDS)
                    else -> commands.poll()
                }

                when (cmd) {
                    Command.Quit -> break
                    Command.Stop -> {
                        if (mode is Mode.Generating && board != null) {
                            try {
                                board.setFixedFrequency(0L)
                            } catch (_: Exception) {
                            }
                        }
                        mode = Mode.Idle
                        onEvent(WorkerEvent.Stopped)
                    }
                    is Command.Generator -> {
                        val freq = cmd.freqHz
                        if (freq == null) {
                            if (board != null) {
                                try {
                                    board.setFixedFrequency(0L)
                                } catch (_: Exception) {
                                }
                            }
                            mode = Mode.Idle
                            onEvent(WorkerEvent.Stopped)
                        } else {
                            if (board == null) {
                                board = tryOpen()
                            }
                            val b = board
                            if (b != null) {
                                try {
                                    b.setFixedFrequency(freq)
                                    mode = Mode.Generating
                                } catch (e: Exception) {
                                    b.close()
                                    board = null
                                    mode = Mode.Idle
                                    onEvent(WorkerEvent.Failed(e.message ?: "error"))
                                }
                            }
                        }
                    }
                    is Command.Start -> {
                        if (board == null) {
                            board = tryOpen()
                        }
                        if (board != null) {
                            mode = Mode.Sweeping(cmd.params)
                        }
                    }
                    null -> {}
                }

                when (val currentMode = mode) {
                    is Mode.Sweeping -> {
                        val b = board ?: continue
                        val params = currentMode.params
                        val pending = ArrayList<Sample>(SEGMENT_POINTS)
                        var pendingOffset = 0
                        var lastSent = System.nanoTime()
                        try {
                            val result = b.sweepSegmented(
                                params = params,
                                segmentPoints = SEGMENT_POINTS,
                                onPoints = { offset, points ->
                                    if (pending.isEmpty()) pendingOffset = offset
                                    pending.addAll(points)
                                    val now = System.nanoTime()
                                    if (now - lastSent >= PROGRESS_INTERVAL_NS) {
                                        onEvent(WorkerEvent.Progress(params, pendingOffset, ArrayList(pending)))
                                        pending.clear()
                                        lastSent = now
                                    }
                                },
                                keepGoing = {
                                    val next = commands.poll()
                                    if (next != null) {
                                        stash = next
                                        false
                                    } else {
                                        true
                                    }
                                },
                            )
                            if (pending.isNotEmpty()) {
                                onEvent(WorkerEvent.Progress(params, pendingOffset, ArrayList(pending)))
                            }
                            if (result != null) {
                                onEvent(WorkerEvent.SweepDone(result))
                            }
                            if (pauseMs > 0L && stash == null) {
                                Thread.sleep(pauseMs)
                            }
                        } catch (e: InterruptedException) {
                            break
                        } catch (e: Exception) {
                            b.close()
                            board = null
                            mode = Mode.Idle
                            onEvent(WorkerEvent.Failed(e.message ?: "sweep failed"))
                        }
                    }
                    Mode.Generating -> {
                        val b = board ?: continue
                        try {
                            val v = b.measure()
                            onEvent(WorkerEvent.Reading(v))
                            Thread.sleep(READING_INTERVAL_MS)
                        } catch (e: InterruptedException) {
                            break
                        } catch (e: Exception) {
                            try {
                                b.setFixedFrequency(0L)
                            } catch (_: Exception) {
                            }
                            b.close()
                            board = null
                            mode = Mode.Idle
                            onEvent(WorkerEvent.Failed(e.message ?: "measure failed"))
                        }
                    }
                    Mode.Idle -> {}
                }
            }
        } finally {
            if (mode is Mode.Generating && board != null) {
                try {
                    board.setFixedFrequency(0L)
                } catch (_: Exception) {
                }
            }
            board?.close()
        }
    }

    private fun tryOpen(): Board? = try {
        Board(openTransport(source))
    } catch (e: Exception) {
        val prefix = if (source is WorkerSource.Serial) "${source.label}: " else ""
        onEvent(WorkerEvent.Failed("$prefix${e.message ?: "open failed"}"))
        null
    }

    companion object {
        private const val PROGRESS_INTERVAL_NS = 30_000_000L
        private const val SEGMENT_POINTS = 100
        private const val READING_INTERVAL_MS = 50L
    }
}
