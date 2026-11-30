#pragma once

#include <QByteArray>
#include <QNetworkAccessManager>
#include <QObject>
#include <QPointer>
#include <QTimer>
#include <QUrl>
#include <QWebSocket>

// Speech to text with Deepgram (nova-3) or Mistral (voxtral-mini-transcribe-3 /
// voxtral-mini-transcribe-realtime-3). Two paths share the result type: live
// streaming over a WebSocket while the key is held, and one batch POST of the
// whole clip (the fallback, and what `reverseuno transcribe` uses).

enum class SttProvider { Deepgram, Mistral };

struct SttResult {
    bool ok = false;
    QString text;
    QString language;
    QString error;
};

namespace SttConfig {
constexpr int kSampleRate = 16000;
constexpr int kBytesPerMs = kSampleRate * 2 / 1000; // mono int16
SttProvider providerFromString(const QString &name);
QString model(SttProvider provider = SttProvider::Deepgram);
QString streamModel(SttProvider provider = SttProvider::Deepgram);
QString batchUrl(SttProvider provider = SttProvider::Deepgram);  // REVERSEUNO_STT_URL overrides (tests)
QString streamUrl(SttProvider provider = SttProvider::Deepgram); // REVERSEUNO_STT_WS_URL likewise
// keyterms: words the model should favour. Only sent with an explicit language on Deepgram.
QUrl buildBatchUrl(const QString &base, const QString &language, const QStringList &keyterms = {},
                   SttProvider provider = SttProvider::Deepgram);
QUrl buildStreamUrl(const QString &base, const QString &language, const QStringList &keyterms = {},
                    SttProvider provider = SttProvider::Deepgram);
QString cleanupUrl(); // REVERSEUNO_CLEANUP_URL overrides the OpenRouter endpoint (tests)
QByteArray wav(const QByteArray &pcm, int sampleRate = kSampleRate);
}

// One POST of a complete WAV.
class Stt : public QObject {
    Q_OBJECT
public:
    explicit Stt(const QString &baseUrl = {}, QObject *parent = nullptr);
    ~Stt() override;
    void transcribe(const QByteArray &wav, const QString &key, const QString &language,
                    const QStringList &keyterms = {}, SttProvider provider = SttProvider::Deepgram);
    void abort(); // finished() is not emitted for an aborted request

signals:
    void finished(const SttResult &result);

private:
    QString m_base;
    QNetworkAccessManager m_network;
    QPointer<QNetworkReply> m_reply;
};

// Optional second pass: a language model fixes misheard words in the transcript.
// Only the text is sent, never audio. finished() always follows run() unless
// aborted; any failure gives the transcript back unchanged.
class Cleanup : public QObject {
    Q_OBJECT
public:
    explicit Cleanup(const QString &url = {}, QObject *parent = nullptr);
    ~Cleanup() override;
    void run(const QString &text, const QString &key, const QStringList &vocabulary);
    void abort();

signals:
    void finished(const QString &text);

private:
    QString m_url;
    QNetworkAccessManager m_network;
    QPointer<QNetworkReply> m_reply;
};

// A live session: frames are queued until the socket opens, then flushed.
class SttStream : public QObject {
    Q_OBJECT
public:
    explicit SttStream(const QString &baseUrl = {}, SttProvider provider = SttProvider::Deepgram,
                       QObject *parent = nullptr);
    ~SttStream() override;
    void start(const QString &key, const QString &language, const QStringList &keyterms = {});
    void sendPcm(const QByteArray &pcm);
    // Sends CloseStream / input_audio.end and waits for completion, at most 2.5 s; finished() always follows.
    void finish();
    void abort(); // finished() is not emitted after this
    // False once the socket failed or closed early; the caller then uses the batch path.
    bool usable() const { return !m_failed; }
    QString text() const;

signals:
    void interim(const QString &text);
    void finished(const SttResult &result);

private:
    void fail();
    void complete(bool allowSuccess);
    void onMessage(const QString &message);
    void flushPending();

    QString m_base;
    SttProvider m_provider;
    QWebSocket m_socket;
    QTimer m_keepAlive, m_connectTimeout, m_finishTimeout;
    QList<QByteArray> m_pending;
    qsizetype m_pendingBytes = 0;
    QStringList m_finals;
    QString m_interim, m_language;
    QStringList m_keyterms;
    bool m_open = false, m_failed = false, m_finishing = false, m_done = false;
};
