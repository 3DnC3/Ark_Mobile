// SPDX-License-Identifier: GPL-2.0-or-later
// Thin JNI wrapper around libzim. This file is GPL-2.0-or-later because it links libzim.

#include <jni.h>

#include <zim/archive.h>
#include <zim/error.h>
#include <zim/item.h>
#include <zim/search.h>
#include <zim/suggestion.h>

#include <cctype>
#include <cstdint>
#include <exception>
#include <stdexcept>
#include <string>
#include <vector>

namespace {

// A full article becomes one Java byte array. The cap stays so the reader
// and chat cannot pull a multi-megabyte page into the heap beside a model.
// Plant identification uses nativeReadPrefix for a bounded leading slice.
constexpr std::uint64_t kMaxItemBytes = 4u * 1024u * 1024u;
constexpr std::uint64_t kPrefixCap = 512u * 1024u;

class JString {
 public:
    JString(JNIEnv* env, jstring value) : env_(env), value_(value), chars_(nullptr) {
        if (value != nullptr) {
            chars_ = env->GetStringUTFChars(value, nullptr);
        }
    }

    ~JString() {
        if (chars_ != nullptr) {
            env_->ReleaseStringUTFChars(value_, chars_);
        }
    }

    JString(const JString&) = delete;
    JString& operator=(const JString&) = delete;

    bool empty() const { return chars_ == nullptr || chars_[0] == '\0'; }

    std::string str() const { return chars_ == nullptr ? std::string() : std::string(chars_); }

 private:
    JNIEnv* env_;
    jstring value_;
    const char* chars_;
};

void throwIo(JNIEnv* env, const std::string& message) {
    if (env->ExceptionCheck()) {
        return;
    }
    jclass type = env->FindClass("java/io/IOException");
    if (type != nullptr) {
        env->ThrowNew(type, message.c_str());
    }
}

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
    jstring result = static_cast<jstring>(env->NewObject(type, ctor, bytes, charset));
    env->DeleteLocalRef(charset);
    env->DeleteLocalRef(bytes);
    return result;
}

zim::Archive* archiveFrom(jlong handle) {
    return reinterpret_cast<zim::Archive*>(handle);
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
    hits.push_back(title);
    hits.push_back(snippet);
}

jobjectArray asStrings(JNIEnv* env, const std::vector<std::string>& values) {
    jclass type = env->FindClass("java/lang/String");
    jobjectArray array = env->NewObjectArray(static_cast<jsize>(values.size()), type, nullptr);
    if (array == nullptr) {
        return nullptr;
    }
    for (jsize index = 0; index < static_cast<jsize>(values.size()); ++index) {
        jstring value = toJString(env, values[static_cast<std::size_t>(index)]);
        if (value == nullptr) {
            return nullptr;
        }
        env->SetObjectArrayElement(array, index, value);
        env->DeleteLocalRef(value);
    }
    return array;
}

bool searchFullText(const zim::Archive& archive, const std::string& query, int limit, std::vector<std::string>& hits) {
    zim::Searcher searcher(archive);
    zim::Search search = searcher.search(zim::Query(query));
    const zim::SearchResultSet results = search.getResults(0, limit);
    for (auto it = results.begin(); it != results.end(); ++it) {
        addHit(hits, limit, it.getPath(), it.getTitle(), it.getSnippet());
    }
    return true;
}

bool isArticleMime(const std::string& mime) {
    std::string lower = mime;
    for (char& ch : lower) {
        ch = static_cast<char>(std::tolower(static_cast<unsigned char>(ch)));
    }
    if (lower.find("javascript") != std::string::npos || lower.find("text/css") != std::string::npos) {
        return false;
    }
    return lower.rfind("text/html", 0) == 0 ||
        lower.rfind("application/xhtml", 0) == 0 ||
        lower.rfind("text/plain", 0) == 0 ||
        lower.rfind("text/markdown", 0) == 0;
}

void rememberPath(std::vector<std::string>& paths, int limit, const std::string& path) {
    if (path.empty() || static_cast<int>(paths.size()) >= limit) {
        return;
    }
    for (const std::string& existing : paths) {
        if (existing == path) {
            return;
        }
    }
    paths.push_back(path);
}

void takeItemPath(std::vector<std::string>& paths, int limit, const zim::Item& item) {
    if (!isArticleMime(item.getMimetype())) {
        return;
    }
    rememberPath(paths, limit, item.getPath());
}

template <typename Range>
void takeTextPaths(Range&& range, int limit, std::vector<std::string>& paths) {
    int seen = 0;
    for (auto& entry : range) {
        if (static_cast<int>(paths.size()) >= limit || seen >= 48) {
            return;
        }
        seen += 1;
        try {
            takeItemPath(paths, limit, entry.getItem(true));
        } catch (const std::exception&) {
        }
    }
}

std::string metadataText(const zim::Archive& archive) {
    static const char* kKeys[] = {
        "Title",
        "Description",
        "Tags",
        "Creator",
        "Publisher",
        "Name",
        "LongDescription",
        "Flavour",
    };
    std::string joined;
    for (const char* key : kKeys) {
        try {
            const std::string value = archive.getMetadata(key);
            if (value.empty() || value.size() > 8192 || value.find('\0') != std::string::npos) {
                continue;
            }
            if (!joined.empty()) {
                joined.push_back('\n');
            }
            joined.append(value);
        } catch (const std::exception&) {
        }
    }
    return joined;
}

// Path-order article filter. Keep this aligned with ZimArticlePlan.acceptsArticlePath.
// Archive::findByPath(string) is a prefix range, so resume uses getEntryByPath(index).
bool acceptsArticlePath(const std::string& path) {
    if (path.empty() || path.find('\0') != std::string::npos || path.find('\\') != std::string::npos) {
        return false;
    }
    const std::size_t cut = path.find_first_of("?#");
    const std::string bare = cut == std::string::npos ? path : path.substr(0, cut);
    if (bare.empty()) return false;
    std::string head;
    std::string last;
    bool skippedEmpty = false;
    std::size_t start = 0;
    int segmentCount = 0;
    while (start <= bare.size()) {
        const std::size_t slash = bare.find('/', start);
        const std::string segment = bare.substr(start, slash == std::string::npos ? std::string::npos : slash - start);
        const bool terminal = slash == std::string::npos;
        if (segment.empty()) {
            if (!terminal) skippedEmpty = true;
        } else {
            if (segment == "." || segment == "..") return false;
            if (segmentCount == 0) head = segment;
            last = segment;
            segmentCount += 1;
        }
        if (terminal) break;
        start = slash + 1;
    }
    if (skippedEmpty || head.empty() || last.empty()) return false;
    if (head.size() == 1) {
        const char ns = head[0];
        if (ns == 'M' || ns == 'X' || ns == 'W' || ns == 'I' || ns == 'U' || ns == 'V' || ns == '-') {
            return false;
        }
    }
    std::string root = head;
    for (char& ch : root) ch = static_cast<char>(std::tolower(static_cast<unsigned char>(ch)));
    if (root == "meta" || root == "skin") return false;
    const std::size_t dot = last.rfind('.');
    if (dot != std::string::npos && dot + 1 < last.size()) {
        std::string ext = last.substr(dot + 1);
        for (char& ch : ext) ch = static_cast<char>(std::tolower(static_cast<unsigned char>(ch)));
        static const char* blocked[] = {
            "css", "js", "mjs", "png", "jpg", "jpeg", "gif", "webp", "svg", "ico",
            "bmp", "tif", "tiff", "woff", "woff2", "ttf", "otf", "eot",
            "mp3", "ogg", "oga", "mp4", "webm", "wav", "flac", "pdf",
            "bin", "zip", "gz", "wasm", nullptr,
        };
        for (int index = 0; blocked[index] != nullptr; ++index) {
            if (ext == blocked[index]) return false;
        }
    }
    return true;
}

bool takeArticle(const zim::Entry& entry, std::string& path) {
    if (entry.isRedirect()) return false;
    try {
        const zim::Item item = entry.getItem(false);
        if (!isArticleMime(item.getMimetype())) return false;
        path = entry.getPath();
        if (path.empty()) path = item.getPath();
        return acceptsArticlePath(path);
    } catch (const std::exception&) {
        return false;
    }
}

std::string entryPathAt(const zim::Archive& archive, zim::entry_index_type index) {
    return archive.getEntryByPath(index).getPath();
}

zim::entry_index_type firstPathAfter(
    const zim::Archive& archive,
    const std::string& after,
    zim::entry_index_type count) {
    if (after.empty() || count == 0) return 0;
    zim::entry_index_type low = 0;
    zim::entry_index_type high = count;
    while (low < high) {
        const zim::entry_index_type mid = low + (high - low) / 2;
        std::string path;
        try {
            path = entryPathAt(archive, mid);
        } catch (const std::exception&) {
            low = mid + 1;
            continue;
        }
        if (path <= after) low = mid + 1;
        else high = mid;
    }
    bool ordered = true;
    try {
        if (low < count && entryPathAt(archive, low) <= after) ordered = false;
        if (low > 0 && entryPathAt(archive, low - 1) > after) ordered = false;
    } catch (const std::exception&) {
        ordered = false;
    }
    if (!ordered) {
        low = 0;
        while (low < count) {
            try {
                if (entryPathAt(archive, low) > after) break;
            } catch (const std::exception&) {
            }
            low += 1;
        }
    }
    return low;
}

jobjectArray batchResult(JNIEnv* env, jobjectArray paths, bool reachedEnd) {
    if (paths == nullptr) return nullptr;
    jclass objectType = env->FindClass("java/lang/Object");
    jobjectArray row = env->NewObjectArray(2, objectType, nullptr);
    if (row == nullptr) return nullptr;
    jclass booleanType = env->FindClass("java/lang/Boolean");
    jmethodID valueOf = env->GetStaticMethodID(booleanType, "valueOf", "(Z)Ljava/lang/Boolean;");
    jobject boxed = env->CallStaticObjectMethod(booleanType, valueOf, static_cast<jboolean>(reachedEnd));
    if (boxed == nullptr) return nullptr;
    env->SetObjectArrayElement(row, 0, paths);
    env->SetObjectArrayElement(row, 1, boxed);
    return row;
}

void searchSuggestions(const zim::Archive& archive, const std::string& query, int limit, std::vector<std::string>& hits) {
    zim::SuggestionSearcher searcher(archive);
    zim::SuggestionSearch suggestion = searcher.suggest(query);
    const zim::SuggestionResultSet results = suggestion.getResults(0, limit);
    for (auto it = results.begin(); it != results.end(); ++it) {
        const zim::SuggestionItem& item = *it;
        addHit(hits, limit, item.getPath(), item.getTitle(), item.getSnippet());
    }
}

}  // namespace

extern "C" JNIEXPORT jlong JNICALL Java_com_example_arkmobile_library_ZimArchive_nativeOpen(JNIEnv* env, jclass, jstring path) {
    JString text(env, path);
    if (env->ExceptionCheck()) {
        return 0;
    }
    if (text.empty()) {
        throwIo(env, "The ZIM path is empty.");
        return 0;
    }
    try {
        auto* archive = new zim::Archive(text.str());
        return reinterpret_cast<jlong>(archive);
    } catch (const std::exception& error) {
        throwIo(env, error.what());
        return 0;
    } catch (...) {
        throwIo(env, "Could not open the ZIM archive.");
        return 0;
    }
}

extern "C" JNIEXPORT void JNICALL Java_com_example_arkmobile_library_ZimArchive_nativeClose(JNIEnv*, jclass, jlong handle) {
    delete archiveFrom(handle);
}

extern "C" JNIEXPORT jstring JNICALL Java_com_example_arkmobile_library_ZimArchive_nativeMainPath(JNIEnv* env, jclass, jlong handle) {
    zim::Archive* archive = archiveFrom(handle);
    if (archive == nullptr) {
        return env->NewStringUTF("");
    }
    try {
        if (!archive->hasMainEntry()) {
            return env->NewStringUTF("");
        }
        zim::Item item = archive->getMainEntry().getItem(true);
        return toJString(env, item.getPath());
    } catch (const std::exception&) {
        return env->NewStringUTF("");
    }
}

extern "C" JNIEXPORT jstring JNICALL Java_com_example_arkmobile_library_ZimArchive_nativeArchiveTitle(JNIEnv* env, jclass, jlong handle) {
    zim::Archive* archive = archiveFrom(handle);
    if (archive == nullptr) {
        return env->NewStringUTF("");
    }
    try {
        return toJString(env, archive->getMetadata("Title"));
    } catch (const std::exception&) {
        try {
            if (archive->hasMainEntry()) {
                return toJString(env, archive->getMainEntry().getTitle());
            }
        } catch (const std::exception&) {
        }
        return env->NewStringUTF("");
    }
}

extern "C" JNIEXPORT jstring JNICALL Java_com_example_arkmobile_library_ZimArchive_nativeMetadataText(JNIEnv* env, jclass, jlong handle) {
    zim::Archive* archive = archiveFrom(handle);
    if (archive == nullptr) {
        return env->NewStringUTF("");
    }
    try {
        return toJString(env, metadataText(*archive));
    } catch (const std::exception&) {
        return env->NewStringUTF("");
    }
}

extern "C" JNIEXPORT jobjectArray JNICALL Java_com_example_arkmobile_library_ZimArchive_nativeTextPaths(JNIEnv* env, jclass, jlong handle, jint limit) {
    zim::Archive* archive = archiveFrom(handle);
    if (archive == nullptr) {
        return asStrings(env, {});
    }
    const int bounded = limit < 1 ? 1 : (limit > 12 ? 12 : limit);
    std::vector<std::string> paths;
    try {
        if (archive->hasMainEntry()) {
            takeItemPath(paths, bounded, archive->getMainEntry().getItem(true));
        }
    } catch (const std::exception&) {
    }
    try {
        takeTextPaths(archive->iterByTitle(), bounded, paths);
    } catch (const std::exception&) {
    }
    if (static_cast<int>(paths.size()) < bounded) {
        try {
            takeTextPaths(archive->iterByPath(), bounded, paths);
        } catch (const std::exception&) {
        }
    }
    return asStrings(env, paths);
}

extern "C" JNIEXPORT jobjectArray JNICALL Java_com_example_arkmobile_library_ZimArchive_nativeArticlePaths(JNIEnv* env, jclass, jlong handle, jint limit) {
    zim::Archive* archive = archiveFrom(handle);
    if (archive == nullptr) {
        return asStrings(env, {});
    }
    const int bounded = limit < 1 ? 1 : limit;
    std::vector<std::string> paths;
    try {
        for (auto& entry : archive->iterByPath()) {
            if (static_cast<int>(paths.size()) >= bounded) {
                break;
            }
            try {
                zim::Item item = entry.getItem(false);
                if (isArticleMime(item.getMimetype())) {
                    paths.push_back(item.getPath());
                }
            } catch (const std::exception&) {
            }
        }
    } catch (const std::exception&) {
    }
    return asStrings(env, paths);
}

extern "C" JNIEXPORT jstring JNICALL Java_com_example_arkmobile_library_ZimArchive_nativeFind(JNIEnv* env, jclass, jlong handle, jstring path) {
    zim::Archive* archive = archiveFrom(handle);
    if (archive == nullptr) {
        return nullptr;
    }
    JString text(env, path);
    if (env->ExceptionCheck() || text.empty()) {
        return nullptr;
    }
    try {
        zim::Item item = archive->getEntryByPath(text.str()).getItem(true);
        return toJString(env, item.getPath());
    } catch (const zim::EntryNotFound&) {
        return nullptr;
    } catch (const std::exception&) {
        return nullptr;
    }
}

extern "C" JNIEXPORT jobjectArray JNICALL Java_com_example_arkmobile_library_ZimArchive_nativeGet(JNIEnv* env, jclass, jlong handle, jstring path) {
    zim::Archive* archive = archiveFrom(handle);
    if (archive == nullptr) {
        return nullptr;
    }
    JString text(env, path);
    if (env->ExceptionCheck() || text.empty()) {
        return nullptr;
    }
    try {
        zim::Entry entry = archive->getEntryByPath(text.str());
        zim::Item item = entry.getItem(true);
        bool oversized = item.getSize() > kMaxItemBytes;
        jbyteArray bytes = env->NewByteArray(0);
        if (!oversized) {
            const zim::Blob blob = item.getData();
            if (blob.size() > kMaxItemBytes) {
                oversized = true;
            } else if (blob.size() > 0 && blob.data() != nullptr) {
                env->DeleteLocalRef(bytes);
                bytes = env->NewByteArray(static_cast<jsize>(blob.size()));
                if (bytes != nullptr) {
                    env->SetByteArrayRegion(
                        bytes,
                        0,
                        static_cast<jsize>(blob.size()),
                        reinterpret_cast<const jbyte*>(blob.data()));
                }
            }
        }
        if (bytes == nullptr || env->ExceptionCheck()) {
            return nullptr;
        }
        jclass objectType = env->FindClass("java/lang/Object");
        jobjectArray row = env->NewObjectArray(5, objectType, nullptr);
        if (row == nullptr) {
            return nullptr;
        }
        jstring itemPath = toJString(env, item.getPath());
        jstring title = toJString(env, item.getTitle());
        jstring mime = toJString(env, item.getMimetype());
        jclass booleanType = env->FindClass("java/lang/Boolean");
        jmethodID valueOf = env->GetStaticMethodID(booleanType, "valueOf", "(Z)Ljava/lang/Boolean;");
        jobject boxed = env->CallStaticObjectMethod(booleanType, valueOf, static_cast<jboolean>(oversized));
        if (itemPath == nullptr || title == nullptr || mime == nullptr || boxed == nullptr) {
            return nullptr;
        }
        env->SetObjectArrayElement(row, 0, itemPath);
        env->SetObjectArrayElement(row, 1, title);
        env->SetObjectArrayElement(row, 2, mime);
        env->SetObjectArrayElement(row, 3, bytes);
        env->SetObjectArrayElement(row, 4, boxed);
        return row;
    } catch (const zim::EntryNotFound&) {
        return nullptr;
    } catch (const std::exception& error) {
        throwIo(env, error.what());
        return nullptr;
    } catch (...) {
        throwIo(env, "Could not read that ZIM entry.");
        return nullptr;
    }
}

// Leading slice of one article. Does not change nativeGet, and never
// allocates more than kPrefixCap on the Java heap.
extern "C" JNIEXPORT jobjectArray JNICALL Java_com_example_arkmobile_library_ZimArchive_nativeReadPrefix(
    JNIEnv* env,
    jclass,
    jlong handle,
    jstring path,
    jint maxBytes) {
    zim::Archive* archive = archiveFrom(handle);
    if (archive == nullptr) {
        return nullptr;
    }
    JString text(env, path);
    if (env->ExceptionCheck() || text.empty()) {
        return nullptr;
    }
    const std::uint64_t requested = maxBytes < 1 ? 1 : static_cast<std::uint64_t>(maxBytes);
    const std::uint64_t bounded = requested > kPrefixCap ? kPrefixCap : requested;
    try {
        zim::Entry entry = archive->getEntryByPath(text.str());
        zim::Item item = entry.getItem(true);
        const std::uint64_t size = item.getSize();
        const std::uint64_t take = size < bounded ? size : bounded;
        jbyteArray bytes = env->NewByteArray(0);
        if (bytes == nullptr || env->ExceptionCheck()) {
            return nullptr;
        }
        if (take > 0) {
            const zim::Blob blob = item.getData(0, static_cast<zim::size_type>(take));
            const std::uint64_t copied = blob.size() < take ? blob.size() : take;
            if (copied > 0 && blob.data() != nullptr) {
                env->DeleteLocalRef(bytes);
                bytes = env->NewByteArray(static_cast<jsize>(copied));
                if (bytes == nullptr || env->ExceptionCheck()) {
                    return nullptr;
                }
                env->SetByteArrayRegion(
                    bytes,
                    0,
                    static_cast<jsize>(copied),
                    reinterpret_cast<const jbyte*>(blob.data()));
            }
        }
        jclass objectType = env->FindClass("java/lang/Object");
        jobjectArray row = env->NewObjectArray(5, objectType, nullptr);
        if (row == nullptr) {
            return nullptr;
        }
        jstring itemPath = toJString(env, item.getPath());
        jstring title = toJString(env, item.getTitle());
        jstring mime = toJString(env, item.getMimetype());
        jclass booleanType = env->FindClass("java/lang/Boolean");
        jmethodID valueOf = env->GetStaticMethodID(booleanType, "valueOf", "(Z)Ljava/lang/Boolean;");
        jobject boxed = env->CallStaticObjectMethod(
            booleanType, valueOf, static_cast<jboolean>(size > take));
        if (itemPath == nullptr || title == nullptr || mime == nullptr || boxed == nullptr) {
            return nullptr;
        }
        env->SetObjectArrayElement(row, 0, itemPath);
        env->SetObjectArrayElement(row, 1, title);
        env->SetObjectArrayElement(row, 2, mime);
        env->SetObjectArrayElement(row, 3, bytes);
        env->SetObjectArrayElement(row, 4, boxed);
        return row;
    } catch (const zim::EntryNotFound&) {
        return nullptr;
    } catch (const std::exception& error) {
        throwIo(env, error.what());
        return nullptr;
    } catch (...) {
        throwIo(env, "Could not read that ZIM entry.");
        return nullptr;
    }
}

extern "C" JNIEXPORT jobjectArray JNICALL Java_com_example_arkmobile_library_ZimArchive_nativeSearch(
    JNIEnv* env,
    jclass,
    jlong handle,
    jstring query,
    jint limit) {
    zim::Archive* archive = archiveFrom(handle);
    if (archive == nullptr) {
        return nullptr;
    }
    JString text(env, query);
    if (env->ExceptionCheck()) {
        return nullptr;
    }
    const int bounded = limit < 1 ? 1 : (limit > 20 ? 20 : limit);
    if (text.empty()) {
        return asStrings(env, {});
    }
    std::vector<std::string> hits;
    try {
        searchFullText(*archive, text.str(), bounded, hits);
        return asStrings(env, hits);
    } catch (const std::runtime_error&) {
        // The archive has no full-text index. Title suggestion is the fallback.
    } catch (const std::exception& error) {
        throwIo(env, error.what());
        return nullptr;
    }
    try {
        searchSuggestions(*archive, text.str(), bounded, hits);
        return asStrings(env, hits);
    } catch (const std::exception&) {
        return nullptr;
    }
}

// Title-index prefix lookup. libzim walks a sorted title list by dichotomy,
// so this does not scan the archive and does not use the full-text search cap.
extern "C" JNIEXPORT jobjectArray JNICALL Java_com_example_arkmobile_library_ZimArchive_nativeFindByTitle(
    JNIEnv* env,
    jclass,
    jlong handle,
    jstring prefix,
    jint limit) {
    zim::Archive* archive = archiveFrom(handle);
    if (archive == nullptr) {
        return nullptr;
    }
    JString text(env, prefix);
    if (env->ExceptionCheck() || text.empty()) {
        return asStrings(env, {});
    }
    const int bounded = limit < 1 ? 1 : (limit > 16 ? 16 : limit);
    std::vector<std::string> hits;
    try {
        auto range = archive->findByTitle(text.str());
        for (const auto& entry : range) {
            if (static_cast<int>(hits.size() / 3) >= bounded) {
                break;
            }
            addHit(hits, bounded, entry.getPath(), entry.getTitle(), "");
        }
    } catch (const std::exception&) {
        return asStrings(env, hits);
    }
    return asStrings(env, hits);
}

extern "C" JNIEXPORT jstring JNICALL Java_com_example_arkmobile_library_ZimArchive_nativeArchiveUuid(
    JNIEnv* env,
    jclass,
    jlong handle) {
    zim::Archive* archive = archiveFrom(handle);
    if (archive == nullptr) return toJString(env, "");
    try {
        return toJString(env, static_cast<std::string>(archive->getUuid()));
    } catch (const std::exception&) {
        return toJString(env, "");
    }
}

extern "C" JNIEXPORT jstring JNICALL Java_com_example_arkmobile_library_ZimArchive_nativeArchiveLanguage(
    JNIEnv* env,
    jclass,
    jlong handle) {
    zim::Archive* archive = archiveFrom(handle);
    if (archive == nullptr) return toJString(env, "");
    try {
        std::string value = archive->getMetadata("Language");
        if (value.size() > 64 || value.find('\0') != std::string::npos) return toJString(env, "");
        while (!value.empty() && (value.back() == ' ' || value.back() == '\n' || value.back() == '\r')) {
            value.pop_back();
        }
        return toJString(env, value);
    } catch (const std::exception&) {
        return toJString(env, "");
    }
}

// Path-ordered article slice. afterPath empty starts at the first entry.
// reachedEnd is true only when the path index is exhausted.
extern "C" JNIEXPORT jobjectArray JNICALL Java_com_example_arkmobile_library_ZimArchive_nativeArticleBatch(
    JNIEnv* env,
    jclass,
    jlong handle,
    jstring afterPath,
    jint limit) {
    zim::Archive* archive = archiveFrom(handle);
    if (archive == nullptr) return nullptr;
    JString after(env, afterPath);
    if (env->ExceptionCheck()) return nullptr;
    const int bounded = limit < 1 ? 1 : limit;
    std::vector<std::string> paths;
    bool reachedEnd = true;
    try {
        const zim::entry_index_type count = archive->getEntryCount();
        zim::entry_index_type index = firstPathAfter(*archive, after.str(), count);
        for (; index < count && static_cast<int>(paths.size()) < bounded; ++index) {
            try {
                const zim::Entry entry = archive->getEntryByPath(index);
                std::string path;
                if (takeArticle(entry, path)) paths.push_back(path);
            } catch (const std::out_of_range&) {
                break;
            } catch (const std::exception&) {
            }
        }
        reachedEnd = index >= count;
    } catch (const std::exception&) {
        return nullptr;
    }
    return batchResult(env, asStrings(env, paths), reachedEnd);
}
