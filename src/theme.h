#pragma once

#include <QFileSystemWatcher>
#include <QLocalSocket>
#include <QObject>
#include <QProcess>
#include <QTimer>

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

    QString accent() const { return m_accent; }
    QString accentForeground() const;
    int radius() const { return m_radius; }
    bool dark() const { return m_dark; }
    QString background() const { return m_background; }
    QString surface() const { return m_surface; }
    QString surfaceAlt() const { return m_surfaceAlt; }
    QString border() const { return m_border; }
    QString foreground() const { return m_foreground; }
    QString muted() const { return m_muted; }
    QString danger() const { return m_danger; }
    QString success() const { return m_success; }
    QString warning() const { return m_warning; }
    QString hudBackground() const;
    QString hudBorder() const;
    QString hudSilver() const;

    Q_INVOKABLE void refreshRounding();

    static QString readAccent(const QString &path);

signals:
    void changed();

private:
    void reload();
    void connectHyprSocket();

    QString m_directory;
    QString m_accent = "#FFD60A";
    bool m_dark = true;
    QString m_background = "#0e0e10";
    QString m_surface = "#17171a";
    QString m_surfaceAlt = "#131316";
    QString m_border = "#2a2a2f";
    QString m_foreground = "#ffffff";
    QString m_muted = "#a4a4ae";
    QString m_danger = "#ff6b6b";
    QString m_success = "#4cd964";
    QString m_warning = "#f5a623";
    QFileSystemWatcher m_watcher;
    QTimer m_debounce;
    QString m_hyprctl;
    int m_radius = 0;
    QProcess m_roundingProcess;
    QTimer m_roundingTimeout;
    QLocalSocket m_hyprSocket;
    QByteArray m_hyprBuffer;
};
