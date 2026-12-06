#include <jni.h>
#include <errno.h>
#include <fcntl.h>
#include <stdint.h>
#include <string.h>
#include <sys/file.h>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <sys/xattr.h>
#include <unistd.h>

#ifndef __NR_renameat2
#if defined(__aarch64__)
#define __NR_renameat2 276
#elif defined(__arm__)
#define __NR_renameat2 382
#elif defined(__x86_64__)
#define __NR_renameat2 316
#elif defined(__i386__)
#define __NR_renameat2 353
#endif
#endif

#ifndef RENAME_NOREPLACE
#define RENAME_NOREPLACE 1
#endif

#define XATTR_ID "user.ark_categorize_id"
#define XATTR_MAX 80

static const char *utf_chars(JNIEnv *env, jstring value) {
    if (value == NULL) return NULL;
    return (*env)->GetStringUTFChars(env, value, NULL);
}

static void release_chars(JNIEnv *env, jstring value, const char *chars) {
    if (value != NULL && chars != NULL) {
        (*env)->ReleaseStringUTFChars(env, value, chars);
    }
}

static int bad_component(const char *name) {
    if (name == NULL || name[0] == '\0') return 1;
    if (strcmp(name, ".") == 0 || strcmp(name, "..") == 0) return 1;
    if (strchr(name, '/') != NULL || strchr(name, '\\') != NULL) return 1;
    return 0;
}

static int checked_component(JNIEnv *env, jstring name, const char **out) {
    jsize utf_len;
    const char *chars;
    if (name == NULL) return -EINVAL;
    utf_len = (*env)->GetStringUTFLength(env, name);
    chars = utf_chars(env, name);
    if (chars == NULL) return -EINVAL;
    if (utf_len <= 0 || (jsize) strlen(chars) != utf_len || bad_component(chars)) {
        release_chars(env, name, chars);
        return -EINVAL;
    }
    *out = chars;
    return 0;
}

static jlongArray stat_values(JNIEnv *env, int err, const struct stat *st) {
    jlong values[7];
    jlongArray array;
    int kind = 0;
    values[0] = err;
    values[1] = 0;
    values[2] = 0;
    values[3] = 0;
    values[4] = 0;
    values[5] = 0;
    values[6] = 0;
    if (err == 0 && st != NULL) {
        if (S_ISREG(st->st_mode)) kind = 1;
        else if (S_ISDIR(st->st_mode)) kind = 2;
        else if (S_ISLNK(st->st_mode)) kind = 3;
        else kind = 4;
        values[1] = (jlong) st->st_dev;
        values[2] = (jlong) st->st_ino;
        values[3] = (jlong) st->st_size;
        values[4] = (jlong) st->st_ctim.tv_sec;
        values[5] = (jlong) st->st_ctim.tv_nsec;
        values[6] = kind;
    }
    array = (*env)->NewLongArray(env, 7);
    if (array == NULL) return NULL;
    (*env)->SetLongArrayRegion(env, array, 0, 7, values);
    return array;
}

JNIEXPORT jint JNICALL Java_com_example_arkmobile_importing_NativeRename_nativeOpenDir(
        JNIEnv *env, jobject thiz, jstring path) {
    const char *chars;
    jsize utf_len;
    int fd;
    (void) thiz;
    if (path == NULL) return -EINVAL;
    utf_len = (*env)->GetStringUTFLength(env, path);
    chars = utf_chars(env, path);
    if (chars == NULL) return -EINVAL;
    if (utf_len <= 0 || (jsize) strlen(chars) != utf_len || chars[0] != '/') {
        release_chars(env, path, chars);
        return -EINVAL;
    }
    do {
        fd = open(chars, O_RDONLY | O_DIRECTORY | O_NOFOLLOW | O_CLOEXEC);
    } while (fd < 0 && errno == EINTR);
    if (fd < 0) {
        int saved = errno;
        release_chars(env, path, chars);
        return -saved;
    }
    release_chars(env, path, chars);
    return fd;
}

JNIEXPORT void JNICALL Java_com_example_arkmobile_importing_NativeRename_nativeClose(
        JNIEnv *env, jobject thiz, jint fd) {
    (void) env;
    (void) thiz;
    if (fd >= 0) close(fd);
}

JNIEXPORT jint JNICALL Java_com_example_arkmobile_importing_NativeRename_nativeFsync(
        JNIEnv *env, jobject thiz, jint fd) {
    int rc;
    (void) env;
    (void) thiz;
    if (fd < 0) return -EBADF;
    do {
        rc = fsync(fd);
    } while (rc < 0 && errno == EINTR);
    return rc == 0 ? 0 : -errno;
}

JNIEXPORT jint JNICALL Java_com_example_arkmobile_importing_NativeRename_nativeFlock(
        JNIEnv *env, jobject thiz, jint fd, jint mode) {
    int op;
    int rc;
    (void) env;
    (void) thiz;
    if (fd < 0) return -EBADF;
    if (mode == 0) op = LOCK_UN;
    else if (mode == 2) op = LOCK_EX | LOCK_NB;
    else op = LOCK_EX;
    do {
        rc = flock(fd, op);
    } while (rc < 0 && errno == EINTR);
    return rc == 0 ? 0 : -errno;
}

JNIEXPORT jint JNICALL Java_com_example_arkmobile_importing_NativeRename_nativeCreateNew(
        JNIEnv *env, jobject thiz, jint dirfd, jstring name) {
    const char *chars = NULL;
    int checked;
    int fd;
    (void) thiz;
    if (dirfd < 0) return -EBADF;
    checked = checked_component(env, name, &chars);
    if (checked != 0) return checked;
    do {
        fd = openat(dirfd, chars, O_CREAT | O_EXCL | O_RDWR | O_CLOEXEC, 0600);
    } while (fd < 0 && errno == EINTR);
    if (fd < 0) {
        int saved = errno;
        release_chars(env, name, chars);
        return -saved;
    }
    release_chars(env, name, chars);
    return fd;
}

JNIEXPORT jint JNICALL Java_com_example_arkmobile_importing_NativeRename_nativeOpenRead(
        JNIEnv *env, jobject thiz, jint dirfd, jstring name) {
    const char *chars = NULL;
    int checked;
    int fd;
    struct stat st;
    (void) thiz;
    if (dirfd < 0) return -EBADF;
    checked = checked_component(env, name, &chars);
    if (checked != 0) return checked;
    do {
        fd = openat(dirfd, chars, O_RDONLY | O_NOFOLLOW | O_CLOEXEC);
    } while (fd < 0 && errno == EINTR);
    if (fd < 0) {
        int saved = errno;
        release_chars(env, name, chars);
        return -saved;
    }
    if (fstat(fd, &st) != 0 || !S_ISREG(st.st_mode)) {
        int saved = errno != 0 ? errno : ELOOP;
        close(fd);
        release_chars(env, name, chars);
        return -saved;
    }
    release_chars(env, name, chars);
    return fd;
}

JNIEXPORT jint JNICALL Java_com_example_arkmobile_importing_NativeRename_nativeWrite(
        JNIEnv *env, jobject thiz, jint fd, jbyteArray data, jint offset, jint length) {
    jbyte *bytes;
    jsize size;
    jint written = 0;
    (void) thiz;
    if (fd < 0 || data == NULL || offset < 0 || length < 0) return -EINVAL;
    size = (*env)->GetArrayLength(env, data);
    if (offset > size || length > size - offset) return -EINVAL;
    bytes = (*env)->GetByteArrayElements(env, data, NULL);
    if (bytes == NULL) return -ENOMEM;
    while (written < length) {
        ssize_t rc = write(fd, bytes + offset + written, (size_t) (length - written));
        if (rc < 0) {
            int saved = errno;
            if (saved == EINTR) continue;
            (*env)->ReleaseByteArrayElements(env, data, bytes, JNI_ABORT);
            return -saved;
        }
        if (rc == 0) break;
        written += (jint) rc;
    }
    (*env)->ReleaseByteArrayElements(env, data, bytes, JNI_ABORT);
    return written;
}

JNIEXPORT jint JNICALL Java_com_example_arkmobile_importing_NativeRename_nativeRead(
        JNIEnv *env, jobject thiz, jint fd, jbyteArray data) {
    jbyte *bytes;
    jsize size;
    ssize_t rc;
    (void) thiz;
    if (fd < 0 || data == NULL) return -EINVAL;
    size = (*env)->GetArrayLength(env, data);
    if (size <= 0) return -EINVAL;
    bytes = (*env)->GetByteArrayElements(env, data, NULL);
    if (bytes == NULL) return -ENOMEM;
    do {
        rc = read(fd, bytes, (size_t) size);
    } while (rc < 0 && errno == EINTR);
    if (rc < 0) {
        int saved = errno;
        (*env)->ReleaseByteArrayElements(env, data, bytes, JNI_ABORT);
        return -saved;
    }
    (*env)->ReleaseByteArrayElements(env, data, bytes, 0);
    return (jint) rc;
}

JNIEXPORT jlongArray JNICALL Java_com_example_arkmobile_importing_NativeRename_nativeFstat(
        JNIEnv *env, jobject thiz, jint fd) {
    struct stat st;
    (void) thiz;
    if (fd < 0) return stat_values(env, EBADF, NULL);
    if (fstat(fd, &st) != 0) return stat_values(env, errno, NULL);
    return stat_values(env, 0, &st);
}

JNIEXPORT jlongArray JNICALL Java_com_example_arkmobile_importing_NativeRename_nativeFstatAt(
        JNIEnv *env, jobject thiz, jint dirfd, jstring name) {
    const char *chars = NULL;
    struct stat st;
    int checked;
    (void) thiz;
    if (dirfd < 0) return stat_values(env, EBADF, NULL);
    checked = checked_component(env, name, &chars);
    if (checked != 0) return stat_values(env, -checked, NULL);
    if (fstatat(dirfd, chars, &st, AT_SYMLINK_NOFOLLOW) != 0) {
        int saved = errno;
        release_chars(env, name, chars);
        return stat_values(env, saved, NULL);
    }
    release_chars(env, name, chars);
    return stat_values(env, 0, &st);
}

JNIEXPORT jint JNICALL Java_com_example_arkmobile_importing_NativeRename_nativeSetXattr(
        JNIEnv *env, jobject thiz, jint fd, jstring value) {
    const char *chars;
    jsize utf_len;
    int rc;
    (void) thiz;
    if (fd < 0 || value == NULL) return -EINVAL;
    utf_len = (*env)->GetStringUTFLength(env, value);
    chars = utf_chars(env, value);
    if (chars == NULL) return -EINVAL;
    if (utf_len <= 0 || utf_len > XATTR_MAX || (jsize) strlen(chars) != utf_len) {
        release_chars(env, value, chars);
        return -EINVAL;
    }
    do {
        rc = fsetxattr(fd, XATTR_ID, chars, (size_t) utf_len, 0);
    } while (rc < 0 && errno == EINTR);
    if (rc != 0) {
        int saved = errno;
        release_chars(env, value, chars);
        return -saved;
    }
    release_chars(env, value, chars);
    return 0;
}

JNIEXPORT jint JNICALL Java_com_example_arkmobile_importing_NativeRename_nativeGetXattr(
        JNIEnv *env, jobject thiz, jint fd, jobjectArray out) {
    char buffer[XATTR_MAX + 1];
    ssize_t rc;
    (void) thiz;
    if (fd < 0 || out == NULL) return -EINVAL;
    do {
        rc = fgetxattr(fd, XATTR_ID, buffer, XATTR_MAX);
    } while (rc < 0 && errno == EINTR);
    if (rc < 0) return -errno;
    if (rc == 0 || rc > XATTR_MAX) return -EINVAL;
    buffer[rc] = '\0';
    if ((ssize_t) strlen(buffer) != rc) return -EINVAL;
    (*env)->SetObjectArrayElement(
            env,
            out,
            0,
            (*env)->NewStringUTF(env, buffer));
    return 0;
}

JNIEXPORT jint JNICALL Java_com_example_arkmobile_importing_NativeRename_nativeRenameNoReplace(
        JNIEnv *env, jobject thiz, jint fromDir, jstring fromName, jint toDir, jstring toName) {
    const char *fromChars = NULL;
    const char *toChars = NULL;
    int checked;
    long rc;
    (void) thiz;
    if (fromDir < 0 || toDir < 0) return -EBADF;
#ifndef __NR_renameat2
    return -ENOSYS;
#else
    checked = checked_component(env, fromName, &fromChars);
    if (checked != 0) return checked;
    checked = checked_component(env, toName, &toChars);
    if (checked != 0) {
        release_chars(env, fromName, fromChars);
        return checked;
    }
    do {
        rc = syscall(__NR_renameat2, fromDir, fromChars, toDir, toChars, RENAME_NOREPLACE);
    } while (rc < 0 && errno == EINTR);
    if (rc != 0) {
        int saved = errno;
        release_chars(env, fromName, fromChars);
        release_chars(env, toName, toChars);
        return -saved;
    }
    release_chars(env, fromName, fromChars);
    release_chars(env, toName, toChars);
    return 0;
#endif
}

JNIEXPORT jint JNICALL Java_com_example_arkmobile_importing_NativeRename_nativeUnlinkAt(
        JNIEnv *env, jobject thiz, jint dirfd, jstring name) {
    const char *chars = NULL;
    int checked;
    int rc;
    (void) thiz;
    if (dirfd < 0) return -EBADF;
    checked = checked_component(env, name, &chars);
    if (checked != 0) return checked;
    do {
        rc = unlinkat(dirfd, chars, 0);
    } while (rc < 0 && errno == EINTR);
    if (rc != 0) {
        int saved = errno;
        release_chars(env, name, chars);
        return -saved;
    }
    release_chars(env, name, chars);
    return 0;
}
