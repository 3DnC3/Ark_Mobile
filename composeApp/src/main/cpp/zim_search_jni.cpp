// SPDX-License-Identifier: GPL-2.0-or-later
// Thin search JNI. This file is GPL-2.0-or-later because it links libzim.
// It is not part of the Apache-2.0 llama.cpp bridge.

#include <jni.h>

#include <zim/archive.h>
#include <zim/search.h>
#include <zim/suggestion.h>

#include <exception>
#include <string>
#include <vector>

namespace {

jstring toJString(JNIEnv* env, const std::string& value) {
    jbyteArray bytes = env->NewByteArray(static_cast<jsize>(value.size()));
    if (bytes == nullptr) {
        return nullptr;
    }
    if (!value.empty()) {
        env->SetByteArrayRegion(
            bytes,
            0,
            static_cast<jsize>(value.size()),
            reinterpret_cast<const jbyte*>(value.data()));
    }
    jclass type = env->FindClass("java/lang/String");
    jmethodID ctor = env->GetMethodID(type, "<init>", "([BLjava/lang/String;)V");
    jstring charset = env->NewStringUTF("UTF-8");
    jstring result = nullptr;
    if (type != nullptr && ctor != nullptr && charset != nullptr) {
        result = static_cast<jstring>(env->NewObject(type, ctor, bytes, charset));
    }
    if (charset != nullptr) {
        env->DeleteLocalRef(charset);
    }
    env->DeleteLocalRef(bytes);
    return result;
}

void addHit(
    std::vector<std::string>& hits,
    int limit,
    const std::string& path,
    const std::string& title,
    const std::string& snippet) {
    if (path.empty() || static_cast<int>(hits.size() / 3) >= limit) {
        return;
    }
    hits.push_back(path);
    hits.push_back(title.size() > 300 ? title.substr(0, 300) : title);
    hits.push_back(snippet.size() > 700 ? snippet.substr(0, 700) : snippet);
}

void searchFullText(const zim::Archive& archive, const std::string& query, int limit, std::vector<std::string>& hits) {
    zim::Searcher searcher(archive);
    zim::Search search = searcher.search(zim::Query(query));
    const zim::SearchResultSet results = search.getResults(0, limit);
    for (auto it = results.begin(); it != results.end(); ++it) {
        addHit(hits, limit, it.getPath(), it.getTitle(), it.getSnippet());
    }
}

void searchTitles(const zim::Archive& archive, const std::string& query, int limit, std::vector<std::string>& hits) {
    zim::SuggestionSearcher suggestions(archive);
    zim::SuggestionSearch search = suggestions.suggest(query);
    const zim::SuggestionResultSet results = search.getResults(0, limit);
    for (auto it = results.begin(); it != results.end(); ++it) {
        const zim::SuggestionItem& item = *it;
        addHit(hits, limit, item.getPath(), item.getTitle(), item.getSnippet());
    }
}

}  // namespace

extern "C" JNIEXPORT jobjectArray JNICALL
Java_com_example_arkmobile_shared_library_ZimSearch_nativeSearch(
    JNIEnv* env,
    jobject,
    jstring jpath,
    jstring jquery,
    jint limit) {
    if (jpath == nullptr || jquery == nullptr || limit <= 0) {
        return nullptr;
    }
    if (limit > 8) {
        limit = 8;
    }
    const char* pathChars = env->GetStringUTFChars(jpath, nullptr);
    const char* queryChars = env->GetStringUTFChars(jquery, nullptr);
    const std::string path = pathChars == nullptr ? std::string() : std::string(pathChars);
    const std::string query = queryChars == nullptr ? std::string() : std::string(queryChars);
    if (pathChars != nullptr) {
        env->ReleaseStringUTFChars(jpath, pathChars);
    }
    if (queryChars != nullptr) {
        env->ReleaseStringUTFChars(jquery, queryChars);
    }
    std::vector<std::string> hits;
    try {
        zim::Archive archive(path);
        try {
            searchFullText(archive, query, static_cast<int>(limit), hits);
        } catch (const std::runtime_error&) {
            // No full-text index. Title suggestion is the fallback.
            hits.clear();
            searchTitles(archive, query, static_cast<int>(limit), hits);
        }
    } catch (const std::exception&) {
    }
    jclass type = env->FindClass("java/lang/String");
    if (type == nullptr) {
        return nullptr;
    }
    jobjectArray array = env->NewObjectArray(static_cast<jsize>(hits.size()), type, nullptr);
    if (array == nullptr) {
        return nullptr;
    }
    for (jsize index = 0; index < static_cast<jsize>(hits.size()); ++index) {
        jstring value = toJString(env, hits[static_cast<std::size_t>(index)]);
        if (value == nullptr) {
            return nullptr;
        }
        env->SetObjectArrayElement(array, index, value);
        env->DeleteLocalRef(value);
    }
    return array;
}
