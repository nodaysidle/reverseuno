// Theme watching follows Omacut (MIT, David Heinemeier Hansson).
#include "theme.h"

#include <QColor>
#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <QHash>
#include <QJsonDocument>
#include <QJsonObject>
#include <QRegularExpression>
#include <QStandardPaths>
#include <cmath>

namespace {

double relativeLuminance(const QColor &c) {
    auto linear = [](double v) { return v <= .04045 ? v / 12.92 : std::pow((v + .055) / 1.055, 2.4); };
    return .2126 * linear(c.redF()) + .7152 * linear(c.greenF()) + .0722 * linear(c.blueF());
}

struct Palette {
    QString accent = "#FFD60A";
    bool dark = true;
    QString background = "#0e0e10";
    QString surface = "#17171a";
    QString surfaceAlt = "#131316";
    QString border = "#2a2a2f";
    QString foreground = "#ffffff";
    QString muted = "#a4a4ae";
    QString danger = "#ff6b6b";
    QString success = "#4cd964";
    QString warning = "#f5a623";
};

Palette readPalette(const QString &path) {
    Palette p;
    QFile file(path);
    if (!file.open(QIODevice::ReadOnly))
        return p;

    const QString text = QString::fromUtf8(file.readAll());
    static const QRegularExpression colorRe(R"re(^\s*([a-zA-Z0-9_]+)\s*=\s*["'](#[0-9a-fA-F]{6})["'])re",
                                            QRegularExpression::MultilineOption);
    static const QRegularExpression modeRe(R"re(^\s*mode\s*=\s*["'](dark|light)["'])re",
                                           QRegularExpression::MultilineOption);

    QHash<QString, QString> colors;
    for (auto it = colorRe.globalMatch(text); it.hasNext();) {
        const auto m = it.next();
        colors.insert(m.captured(1), m.captured(2));
    }

    auto pick = [&](std::initializer_list<const char *> keys, const QString &fallback) {
        for (const char *k : keys) {
            const auto it = colors.constFind(QLatin1String(k));
            if (it != colors.constEnd())
                return it.value();
        }
        return fallback;
    };

    p.accent = pick({"accent"}, p.accent);
    p.background = pick({"darker_background", "background"}, p.background);
    p.surface = pick({"dark_background", "background"}, p.surface);
    p.surfaceAlt = pick({"background", "dark_background"}, p.surfaceAlt);
    p.border = pick({"lighter_background", "selection"}, p.border);
    p.foreground = pick({"bright_foreground", "foreground"}, p.foreground);
    p.muted = pick({"light_foreground", "muted"}, p.muted);
    p.danger = pick({"red", "bright_red"}, p.danger);
    p.success = pick({"green", "bright_green"}, p.success);
    p.warning = pick({"yellow", "orange", "bright_yellow"}, p.warning);

    const auto modeMatch = modeRe.match(text);
    if (modeMatch.hasMatch())
        p.dark = modeMatch.captured(1) != "light";
    else if (colors.contains("background") || colors.contains("darker_background"))
        p.dark = relativeLuminance(QColor(p.background)) <= 0.45;

    return p;
}

} // namespace

Theme::Theme(const QString &directory, QObject *parent, const QString &hyprctl)
    : QObject(parent),
      m_directory(directory.isEmpty() ? QDir::homePath() + "/.local/state/omarchy/current" : directory) {
    m_debounce.setSingleShot(true);
    m_debounce.setInterval(80);
    connect(&m_watcher, &QFileSystemWatcher::directoryChanged, this, [this] { m_debounce.start(); });
    connect(&m_watcher, &QFileSystemWatcher::fileChanged, this, [this] { m_debounce.start(); });
    connect(&m_debounce, &QTimer::timeout, this, &Theme::reload);

    // Corners follow Hyprland's effective rounding, which themes and personal
    // overrides can both set, so ask hyprctl rather than reading its config.
    // Without Hyprland the corners stay sharp, like Omarchy's default.
    m_hyprctl = !hyprctl.isEmpty() ? hyprctl
              : directory.isEmpty() && !qEnvironmentVariableIsEmpty("HYPRLAND_INSTANCE_SIGNATURE")
                  ? QStandardPaths::findExecutable("hyprctl") : QString();
    m_roundingTimeout.setSingleShot(true);
    m_roundingTimeout.setInterval(500);
    connect(&m_roundingTimeout, &QTimer::timeout, &m_roundingProcess, &QProcess::kill);
    connect(&m_roundingProcess, &QProcess::errorOccurred, this, [this] { m_roundingTimeout.stop(); });
    connect(&m_roundingProcess, &QProcess::finished, this, [this](int code, QProcess::ExitStatus status) {
        m_roundingTimeout.stop();
        const auto value = QJsonDocument::fromJson(m_roundingProcess.readAllStandardOutput()).object().value("int");
        if (code != 0 || status != QProcess::NormalExit || !value.isDouble() || value.toInt(-1) < 0)
            return;
        if (value.toInt() != m_radius) {
            m_radius = value.toInt();
            emit changed();
        }
    });
    if (directory.isEmpty() && !m_hyprctl.isEmpty())
        connectHyprSocket();
    reload();
}

Theme::~Theme() {
    m_hyprSocket.disconnect(this);
    m_hyprSocket.abort();
    m_roundingProcess.disconnect(this);
    m_roundingTimeout.stop();
    if (m_roundingProcess.state() != QProcess::NotRunning) {
        m_roundingProcess.kill();
        m_roundingProcess.waitForFinished(1000);
    }
}

void Theme::connectHyprSocket() {
    const QString sig = qEnvironmentVariable("HYPRLAND_INSTANCE_SIGNATURE");
    const QString runtime = qEnvironmentVariable("XDG_RUNTIME_DIR");
    if (sig.isEmpty() || runtime.isEmpty())
        return;
    connect(&m_hyprSocket, &QLocalSocket::readyRead, this, [this] {
        m_hyprBuffer.append(m_hyprSocket.readAll());
        while (true) {
            const qsizetype nl = m_hyprBuffer.indexOf('\n');
            if (nl < 0)
                break;
            const QByteArray line = m_hyprBuffer.left(nl);
            m_hyprBuffer.remove(0, nl + 1);
            if (line.startsWith("configreloaded>>"))
                refreshRounding();
        }
    });
    m_hyprSocket.connectToServer(runtime + "/hypr/" + sig + "/.socket2.sock");
}

void Theme::refreshRounding() {
    if (m_hyprctl.isEmpty() || m_roundingProcess.state() != QProcess::NotRunning)
        return;
    m_roundingProcess.start(m_hyprctl, {"-j", "getoption", "decoration:rounding"});
    m_roundingTimeout.start();
}

QString Theme::readAccent(const QString &path) {
    return readPalette(path).accent;
}

// Black or white, whichever reads on the accent (WCAG relative luminance).
QString Theme::accentForeground() const {
    return relativeLuminance(QColor(m_accent)) > .179 ? "black" : "white";
}

namespace {
QString blendHex(const QColor &a, const QColor &b, double t) {
    const double u = 1.0 - t;
    return QColor::fromRgbF(a.redF() * u + b.redF() * t,
                            a.greenF() * u + b.greenF() * t,
                            a.blueF() * u + b.blueF() * t)
        .name(QColor::HexRgb);
}
} // namespace

// Dark floating pill surface: tracks dark Omarchy themes directly and stays
// dark with a subtle live theme tint when a light Omarchy theme is active.
QString Theme::hudBackground() const {
    if (m_dark) {
        const QColor bg(m_background);
        return relativeLuminance(bg) > 0.06 ? blendHex(bg, QColor("#0c0d10"), 0.35) : m_background;
    }
    return blendHex(QColor("#141519"), QColor(m_accent), 0.10);
}

QString Theme::hudBorder() const {
    if (m_dark)
        return m_border;
    return blendHex(QColor("#2f323a"), QColor(m_accent), 0.22);
}

QString Theme::hudSilver() const {
    return m_dark ? blendHex(QColor("#cfd4de"), QColor(m_foreground), 0.35)
                  : blendHex(QColor("#d4d8e2"), QColor(m_accent), 0.10);
}

void Theme::reload() {
    refreshRounding();
    const auto paths = m_watcher.files() + m_watcher.directories();
    if (!paths.isEmpty())
        m_watcher.removePaths(paths);

    // A theme switch replaces symlinks and files, so watch the parents too and
    // re-arm after every change. Watching the nearest existing ancestor means
    // installing Omarchy later works without restarting the app.
    QString ancestor = m_directory;
    while (!QFileInfo::exists(ancestor) && ancestor != "/")
        ancestor = QFileInfo(ancestor).absolutePath();
    QStringList candidates{ancestor, QFileInfo(ancestor).absolutePath(), m_directory,
                           m_directory + "/theme", m_directory + "/theme/colors.toml"};
    candidates.removeDuplicates();
    for (const auto &path : candidates)
        if (QFileInfo::exists(path))
            m_watcher.addPath(path);

    const Palette next = readPalette(m_directory + "/theme/colors.toml");
    const bool paletteChanged = next.accent != m_accent || next.dark != m_dark ||
                                next.background != m_background || next.surface != m_surface ||
                                next.surfaceAlt != m_surfaceAlt || next.border != m_border ||
                                next.foreground != m_foreground || next.muted != m_muted ||
                                next.danger != m_danger || next.success != m_success ||
                                next.warning != m_warning;
    if (paletteChanged) {
        m_accent = next.accent;
        m_dark = next.dark;
        m_background = next.background;
        m_surface = next.surface;
        m_surfaceAlt = next.surfaceAlt;
        m_border = next.border;
        m_foreground = next.foreground;
        m_muted = next.muted;
        m_danger = next.danger;
        m_success = next.success;
        m_warning = next.warning;
        emit changed();
    }
}
