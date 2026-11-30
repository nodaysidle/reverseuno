#include "config.h"

#include <QCoreApplication>
#include <QDateTime>
#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QSaveFile>

QString Config::defaultPath() { return QDir::homePath() + "/.config/reverseuno/config.json"; }

bool Config::keyFromEnvironment() const {
    const char *var = provider == "mistral" ? "MISTRAL_API_KEY" : "DEEPGRAM_API_KEY";
    return !qEnvironmentVariable(var).trimmed().isEmpty();
}

QString Config::cleanupKey() { return qEnvironmentVariable("OPENROUTER_API_KEY").trimmed(); }

QString Config::effectiveKey() const {
    const char *var = provider == "mistral" ? "MISTRAL_API_KEY" : "DEEPGRAM_API_KEY";
    const QString env = qEnvironmentVariable(var).trimmed();
    const QString &saved = provider == "mistral" ? mistralApiKey : apiKey;
    return env.isEmpty() ? saved : env;
}

Config Config::load(const QString &path) {
    Config config;
    QFile file(path);
    if (!file.open(QIODevice::ReadOnly))
        return config;
    const QByteArray data = file.readAll();
    file.close();
    QJsonParseError error;
    const QJsonDocument document = QJsonDocument::fromJson(data, &error);
    if (error.error != QJsonParseError::NoError || !document.isObject()) {
        // Keep what was there; the next save would otherwise overwrite it.
        QFile::rename(path, path + ".corrupt-" + QString::number(QDateTime::currentSecsSinceEpoch()));
        return config;
    }
    const QJsonObject object = document.object();
    config.provider = object.value("provider").toString(config.provider);
    if (config.provider != "deepgram" && config.provider != "mistral")
        config.provider = "deepgram";
    config.apiKey = object.value("apiKey").toString().trimmed();
    config.mistralApiKey = object.value("mistralApiKey").toString().trimmed();
    config.language = object.value("language").toString(config.language);
    config.insertMode = object.value("insertMode").toString(config.insertMode);
    config.microphone = object.value("microphone").toString();
    config.showHud = object.value("showHud").toBool(true);
    config.cleanup = object.value("cleanup").toBool(false);
    for (const QJsonValue &word : object.value("vocabulary").toArray())
        if (!word.toString().trimmed().isEmpty())
            config.vocabulary << word.toString().trimmed();
    if (config.insertMode != "paste" && config.insertMode != "type" && config.insertMode != "copy")
        config.insertMode = "paste";
    return config;
}

QString Config::save(const QString &path) const {
    const QString dirPath = QFileInfo(path).absolutePath();
    if (!QDir().mkpath(dirPath))
        return QCoreApplication::translate("Config", "Could not create %1").arg(dirPath);
    QFile::setPermissions(dirPath, QFileDevice::ReadOwner | QFileDevice::WriteOwner | QFileDevice::ExeOwner);
    QJsonObject object{{"language", language}, {"insertMode", insertMode}, {"showHud", showHud}};
    if (provider != "deepgram")
        object.insert("provider", provider);
    if (!apiKey.isEmpty())
        object.insert("apiKey", apiKey);
    if (!mistralApiKey.isEmpty())
        object.insert("mistralApiKey", mistralApiKey);
    if (!microphone.isEmpty())
        object.insert("microphone", microphone);
    if (cleanup)
        object.insert("cleanup", true);
    if (!vocabulary.isEmpty())
        object.insert("vocabulary", QJsonArray::fromStringList(vocabulary));

    QSaveFile file(path);
    if (!file.open(QIODevice::WriteOnly))
        return file.errorString();
    if (!file.setPermissions(QFileDevice::ReadOwner | QFileDevice::WriteOwner)) {
        file.cancelWriting();
        return file.errorString().isEmpty() ? QCoreApplication::translate("Config", "Could not set permissions on %1").arg(path)
                                            : file.errorString();
    }
    file.write(QJsonDocument(object).toJson());
    return file.commit() ? QString() : file.errorString();
}
