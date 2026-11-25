import QtQuick
import QtQuick.Controls

// Non-focus-stealing floating HUD pill anchored top-center below the Omarchy bar.
// Uses LayerShellQt on Wayland (configured in main.cpp) and falls back to a
// frameless non-activating overlay window elsewhere.
Window {
    id: hud
    objectName: "hudWindow"
    title: "reverseuno-hud"
    flags: Qt.FramelessWindowHint | Qt.WindowStaysOnTopHint | Qt.WindowDoesNotAcceptFocus
    color: "transparent"

    property bool active: false
    property real smoothAmp: 0.0
    property real phase: 0.0

    readonly property color bgColor: theme.hudBackground
    readonly property color borderColor: theme.hudBorder
    readonly property color silverColor: theme.hudSilver
    readonly property color dangerColor: theme.danger

    readonly property bool isListening: backend.state === "listening"
    readonly property bool isWorking: backend.state === "transcribing" || backend.state === "inserting"
    readonly property bool isDone: backend.state === "done"
    readonly property bool isError: backend.state === "error"
    readonly property bool showWaves: isListening || isWorking

    readonly property int targetWidth: isError
        ? Math.min(420, Math.max(220, statusLabel.implicitWidth + 40))
        : isDone ? Math.min(240, Math.max(156, statusLabel.implicitWidth + 36))
        : 188

    width: targetWidth
    height: 38
    minimumWidth: targetWidth
    maximumWidth: targetWidth
    minimumHeight: 38
    maximumHeight: 38

    // Fallback screen positioning when LayerShellQt is not active.
    x: Math.round((Screen.width - width) / 2)
    y: 44

    visible: backend.showHud && (active || pill.opacity > 0.01)

    Component.onCompleted: syncState()

    function syncState() {
        if (!backend.showHud) {
            hideTimer.stop()
            active = false
            return
        }
        const s = backend.state
        if (s === "listening" || s === "transcribing" || s === "inserting") {
            hideTimer.stop()
            active = true
        } else if (s === "done") {
            active = true
            hideTimer.interval = 800
            hideTimer.restart()
        } else if (s === "error") {
            active = true
            hideTimer.interval = 4000
            hideTimer.restart()
        } else {
            hideTimer.stop()
            active = false
        }
    }

    Connections {
        target: backend
        function onStateChanged() { hud.syncState() }
        function onSettingsChanged() { hud.syncState() }
        function onErrorChanged() {
            if (backend.error.length > 0 && backend.state === "error")
                hud.syncState()
        }
    }

    Timer {
        id: hideTimer
        repeat: false
        onTriggered: hud.active = false
    }

    Timer {
        id: waveTimer
        interval: 16
        repeat: true
        running: hud.visible && hud.showWaves
        onTriggered: {
            let target = 0.0
            if (hud.isListening) {
                const levels = backend.levels
                const n = levels ? levels.length : 0
                if (n > 0) {
                    const tail = Math.min(4, n)
                    let sum = 0.0
                    for (let i = n - tail; i < n; ++i)
                        sum += Number(levels[i]) || 0.0
                    target = Math.min(1.0, sum / tail)
                }
                hud.phase += 0.075 + target * 0.085
            } else {
                // Calm, slow shimmer while transcribing / inserting.
                target = 0.14
                hud.phase += 0.042
            }
            const rate = target > hud.smoothAmp ? 0.28 : 0.12
            hud.smoothAmp += (target - hud.smoothAmp) * rate
            waveCanvas.requestPaint()
        }
    }

    Rectangle {
        id: pill
        anchors.fill: parent
        radius: height / 2
        color: Qt.alpha(hud.bgColor, 0.92)
        border.width: 1
        border.color: hud.isError ? Qt.alpha(hud.dangerColor, 0.72) : Qt.alpha(hud.borderColor, 0.78)
        opacity: hud.active ? 1.0 : 0.0

        Behavior on opacity {
            NumberAnimation { duration: 180; easing.type: Easing.OutCubic }
        }

        // Subtle inner top hairline sheen for glass-like depth on dark pill.
        Rectangle {
            anchors.fill: parent
            anchors.margins: 1
            radius: height / 2
            color: "transparent"
            border.width: 1
            border.color: Qt.rgba(1, 1, 1, 0.05)
        }

        Canvas {
            id: waveCanvas
            anchors.fill: parent
            anchors.leftMargin: 16
            anchors.rightMargin: 16
            anchors.topMargin: 4
            anchors.bottomMargin: 4
            visible: hud.showWaves

            onPaint: {
                const ctx = getContext("2d")
                const w = width
                const h = height
                ctx.clearRect(0, 0, w, h)
                if (w <= 4 || h <= 4)
                    return

                const cy = h * 0.5
                const r = Math.round(hud.silverColor.r * 255)
                const g = Math.round(hud.silverColor.g * 255)
                const b = Math.round(hud.silverColor.b * 255)

                const listening = hud.isListening
                const amp = listening ? (1.6 + hud.smoothAmp * (h * 0.38)) : 2.6

                // Three layered translucent muted-silver organic wave ribbons.
                const layers = [
                    { freq: 1.85, speed: 0.70, offset: 2.1, scale: 0.55, alpha: 0.16, line: 1.0 },
                    { freq: 3.10, speed: 1.15, offset: 0.9, scale: 0.78, alpha: 0.34, line: 1.25 },
                    { freq: 2.35, speed: 1.00, offset: 0.0, scale: 1.00, alpha: 0.70, line: 1.6 }
                ]

                ctx.lineCap = "round"
                ctx.lineJoin = "round"

                const steps = 64
                for (let li = 0; li < layers.length; ++li) {
                    const L = layers[li]
                    ctx.beginPath()
                    for (let i = 0; i <= steps; ++i) {
                        const t = i / steps
                        const x = t * w
                        // Hann-style edge taper so waves fade cleanly to flat at both ends.
                        const env = Math.pow(Math.sin(Math.PI * t), 1.65)
                        const theta = t * Math.PI * 2.0 * L.freq + hud.phase * L.speed + L.offset
                        const harmonic = Math.sin(theta) * 0.72 + Math.sin(theta * 1.63 - hud.phase * 0.55) * 0.28
                        const y = cy + harmonic * amp * L.scale * env
                        if (i === 0)
                            ctx.moveTo(x, y)
                        else
                            ctx.lineTo(x, y)
                    }
                    ctx.strokeStyle = "rgba(" + r + "," + g + "," + b + "," + L.alpha + ")"
                    ctx.lineWidth = L.line
                    ctx.stroke()
                }
            }
        }

        Label {
            id: statusLabel
            anchors.centerIn: parent
            width: Math.min(implicitWidth, pill.width - 32)
            visible: hud.isDone || hud.isError
            horizontalAlignment: Text.AlignHCenter
            elide: Text.ElideRight
            font.pixelSize: 12
            font.weight: hud.isError ? Font.Medium : Font.Normal
            color: hud.isError ? hud.dangerColor : Qt.alpha(hud.silverColor, 0.85)
            text: hud.isError ? backend.error
                : (backend.notice.length > 0 ? backend.notice : qsTr("Done"))
        }

        TapHandler {
            enabled: hud.isError
            onTapped: backend.show()
        }
    }
}
