#pragma once

#include <QFileSystemWatcher>
#include <QLocalSocket>
#include <QObject>
#include <QProcess>
#include <QTimer>

// Omarchy theme colours; the defaults are used until (or unless) a theme is read.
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

    bool operator==(const Palette &o) const {
        return accent == o.accent && dark == o.dark && background == o.background && surface == o.surface &&
               surfaceAlt == o.surfaceAlt && border == o.border && foreground == o.foreground && muted == o.muted &&
               danger == o.danger && success == o.success && warning == o.warning;
    }
    bool operator!=(const Palette &o) const { return !(*this == o); }
};

class Theme : public QObject {
    Q_OBJECT
    Q_PROPERTY(QString accent READ accent NOTIFY changed)
    Q_PROPERTY(QString accentForeground READ accentForeground NOTIFY changed)
    Q_PROPERTY(int radius READ radius NOTIFY changed)
    Q_PROPERTY(bool dark READ dark NOTIFY changed)
    Q_PROPERTY(QString background READ background NOTIFY changed)
    Q_PROPERTY(QString surface READ surface NOTIFY changed)
    Q_PROPERTY(QString surfaceAlt READ surfaceAlt NOTIFY changed)
    Q_PROPERTY(QString border READ border NOTIFY changed)
    Q_PROPERTY(QString foreground READ foreground NOTIFY changed)
    Q_PROPERTY(QString muted READ muted NOTIFY changed)
    Q_PROPERTY(QString danger READ danger NOTIFY changed)
    Q_PROPERTY(QString success READ success NOTIFY changed)
    Q_PROPERTY(QString warning READ warning NOTIFY changed)
    Q_PROPERTY(QString hudBackground READ hudBackground NOTIFY changed)
    Q_PROPERTY(QString hudBorder READ hudBorder NOTIFY changed)
    Q_PROPERTY(QString hudSilver READ hudSilver NOTIFY changed)

public:
    explicit Theme(const QString &currentDirectory = {}, QObject *parent = nullptr, const QString &hyprctl = {});
    ~Theme() override;

    QString accent() const { return m_palette.accent; }
    QString accentForeground() const;
    int radius() const { return m_radius; }
    bool dark() const { return m_palette.dark; }
    QString background() const { return m_palette.background; }
    QString surface() const { return m_palette.surface; }
    QString surfaceAlt() const { return m_palette.surfaceAlt; }
    QString border() const { return m_palette.border; }
    QString foreground() const { return m_palette.foreground; }
    QString muted() const { return m_palette.muted; }
    QString danger() const { return m_palette.danger; }
    QString success() const { return m_palette.success; }
    QString warning() const { return m_palette.warning; }
    QString hudBackground() const;
    QString hudBorder() const;
    QString hudSilver() const;

    Q_INVOKABLE void refreshRounding();

signals:
    void changed();

private:
    void reload();
    void connectHyprSocket();

    QString m_directory;
    Palette m_palette;
    QFileSystemWatcher m_watcher;
    QTimer m_debounce;
    QString m_hyprctl;
    int m_radius = 0;
    QProcess m_roundingProcess;
    QTimer m_roundingTimeout;
    QLocalSocket m_hyprSocket;
    QByteArray m_hyprBuffer;
};
