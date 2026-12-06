#include <jni.h>
#include <errno.h>
#include <fcntl.h>
#include <limits.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <unistd.h>

#ifndef PATH_MAX
#define PATH_MAX 4096
#endif

#define KIND_NONE 0
#define KIND_REG 1
#define KIND_DIR 2
#define KIND_LNK 3
#define KIND_OTHER 4

static int kind_of(mode_t mode) {
    if (S_ISLNK(mode)) return KIND_LNK;
    if (S_ISDIR(mode)) return KIND_DIR;
    if (S_ISREG(mode)) return KIND_REG;
    return KIND_OTHER;
}

static const char *utf_name(JNIEnv *env, jstring name) {
    if (name == NULL) return NULL;
    return (*env)->GetStringUTFChars(env, name, NULL);
}

static void release_name(JNIEnv *env, jstring name, const char *chars) {
    if (name != NULL && chars != NULL) {
        (*env)->ReleaseStringUTFChars(env, name, chars);
    }
}

static jlongArray stat_array(JNIEnv *env, int err, int kind, jlong dev, jlong ino) {
    jlong values[4];
    jlongArray array;
    values[0] = (jlong) err;
    values[1] = (jlong) kind;
    values[2] = dev;
    values[3] = ino;
    array = (*env)->NewLongArray(env, 4);
    if (array == NULL) return NULL;
    (*env)->SetLongArrayRegion(env, array, 0, 4, values);
    return array;
}

static int open_dir_at(int dirfd, const char *name) {
    int fd;
    do {
        fd = openat(dirfd, name, O_RDONLY | O_DIRECTORY | O_NOFOLLOW | O_CLOEXEC);
    } while (fd < 0 && errno == EINTR);
    return fd;
}

JNIEXPORT jint JNICALL Java_com_example_arkmobile_importing_NativeMarkerFs_nativeOpenRoot(JNIEnv *env, jobject thiz) {
    int fd;
    (void) env;
    (void) thiz;
    do {
        fd = open("/", O_RDONLY | O_DIRECTORY | O_NOFOLLOW | O_CLOEXEC);
    } while (fd < 0 && errno == EINTR);
    if (fd < 0) return -errno;
    return fd;
}

JNIEXPORT jint JNICALL Java_com_example_arkmobile_importing_NativeMarkerFs_nativeOpenAbsolute(
        JNIEnv *env, jobject thiz, jstring path) {
    const char *chars;
    jsize utf_len;
    int fd;
    (void) thiz;
    if (path == NULL) return -EINVAL;
    utf_len = (*env)->GetStringUTFLength(env, path);
    chars = utf_name(env, path);
    if (chars == NULL) return -EINVAL;
    if (utf_len <= 0 || (jsize) strlen(chars) != utf_len || chars[0] != '/') {
        release_name(env, path, chars);
        return -EINVAL;
    }
    do {
        fd = open(chars, O_RDONLY | O_DIRECTORY | O_NOFOLLOW | O_CLOEXEC);
    } while (fd < 0 && errno == EINTR);
    if (fd < 0) {
        int saved = errno;
        release_name(env, path, chars);
        return -saved;
    }
    release_name(env, path, chars);
    return fd;
}

JNIEXPORT jint JNICALL Java_com_example_arkmobile_importing_NativeMarkerFs_nativeOpenDir(
        JNIEnv *env, jobject thiz, jint dirfd, jstring name) {
    const char *chars;
    int fd;
    (void) thiz;
    chars = utf_name(env, name);
    if (chars == NULL) return -EINVAL;
    fd = open_dir_at(dirfd, chars);
    if (fd < 0) {
        int saved = errno;
        release_name(env, name, chars);
        return -saved;
    }
    release_name(env, name, chars);
    return fd;
}

JNIEXPORT jint JNICALL Java_com_example_arkmobile_importing_NativeMarkerFs_nativeDup(JNIEnv *env, jobject thiz, jint dirfd) {
    int fd;
    (void) env;
    (void) thiz;
    do {
        fd = fcntl(dirfd, F_DUPFD_CLOEXEC, 0);
    } while (fd < 0 && errno == EINTR);
    if (fd < 0) return -errno;
    return fd;
}

JNIEXPORT void JNICALL Java_com_example_arkmobile_importing_NativeMarkerFs_nativeClose(JNIEnv *env, jobject thiz, jint fd) {
    (void) env;
    (void) thiz;
    if (fd >= 0) close(fd);
}

JNIEXPORT jlongArray JNICALL Java_com_example_arkmobile_importing_NativeMarkerFs_nativeFstat(JNIEnv *env, jobject thiz, jint dirfd) {
    struct stat st;
    int rc;
    (void) thiz;
    do {
        rc = fstat(dirfd, &st);
    } while (rc < 0 && errno == EINTR);
    if (rc < 0) return stat_array(env, errno, KIND_NONE, 0, 0);
    return stat_array(env, 0, kind_of(st.st_mode), (jlong) st.st_dev, (jlong) st.st_ino);
}

JNIEXPORT jlongArray JNICALL Java_com_example_arkmobile_importing_NativeMarkerFs_nativeFstatat(
        JNIEnv *env, jobject thiz, jint dirfd, jstring name, jboolean follow) {
    struct stat st;
    const char *chars;
    int flags;
    int rc;
    (void) thiz;
    chars = utf_name(env, name);
    if (chars == NULL) return stat_array(env, EINVAL, KIND_NONE, 0, 0);
    flags = follow ? 0 : AT_SYMLINK_NOFOLLOW;
    do {
        rc = fstatat(dirfd, chars, &st, flags);
    } while (rc < 0 && errno == EINTR);
    if (rc < 0) {
        int saved = errno;
        release_name(env, name, chars);
        return stat_array(env, saved, KIND_NONE, 0, 0);
    }
    release_name(env, name, chars);
    return stat_array(env, 0, kind_of(st.st_mode), (jlong) st.st_dev, (jlong) st.st_ino);
}

JNIEXPORT jbyteArray JNICALL Java_com_example_arkmobile_importing_NativeMarkerFs_nativeReadlink(
        JNIEnv *env, jobject thiz, jint dirfd, jstring name, jintArray errno_out) {
    char buf[PATH_MAX];
    const char *chars;
    ssize_t n;
    jint err;
    jbyteArray bytes;
    (void) thiz;
    if (errno_out == NULL || (*env)->GetArrayLength(env, errno_out) < 1) return NULL;
    chars = utf_name(env, name);
    if (chars == NULL) {
        err = EINVAL;
        (*env)->SetIntArrayRegion(env, errno_out, 0, 1, &err);
        return (*env)->NewByteArray(env, 0);
    }
    do {
        n = readlinkat(dirfd, chars, buf, sizeof(buf));
    } while (n < 0 && errno == EINTR);
    if (n < 0) {
        err = errno;
        release_name(env, name, chars);
        (*env)->SetIntArrayRegion(env, errno_out, 0, 1, &err);
        return (*env)->NewByteArray(env, 0);
    }
    release_name(env, name, chars);
    /* readlinkat does not say whether a full buffer was truncated. */
    if (n >= (ssize_t) sizeof(buf)) {
        err = ENAMETOOLONG;
        (*env)->SetIntArrayRegion(env, errno_out, 0, 1, &err);
        return (*env)->NewByteArray(env, 0);
    }
    err = 0;
    (*env)->SetIntArrayRegion(env, errno_out, 0, 1, &err);
    bytes = (*env)->NewByteArray(env, (jsize) n);
    if (bytes == NULL) return NULL;
    (*env)->SetByteArrayRegion(env, bytes, 0, (jsize) n, (const jbyte *) buf);
    return bytes;
}

static void set_errno(JNIEnv *env, jintArray errno_out, jint err) {
    if (errno_out == NULL || (*env)->ExceptionCheck(env)) return;
    if ((*env)->GetArrayLength(env, errno_out) < 1) return;
    (*env)->SetIntArrayRegion(env, errno_out, 0, 1, &err);
}

/* Copy raw name bytes and append a NUL. Does not use GetStringUTFChars. */
static int copy_component(JNIEnv *env, jbyteArray name, char *buf, size_t cap) {
    jsize len;
    jsize i;
    if (name == NULL) return EINVAL;
    len = (*env)->GetArrayLength(env, name);
    if (len <= 0 || (size_t) len >= cap) return len <= 0 ? EINVAL : ENAMETOOLONG;
    (*env)->GetByteArrayRegion(env, name, 0, len, (jbyte *) buf);
    if ((*env)->ExceptionCheck(env)) return EIO;
    for (i = 0; i < len; i++) {
        unsigned char c = (unsigned char) buf[i];
        if (c == 0 || c == '/' || c == '\\') return EINVAL;
    }
    buf[len] = 0;
    return 0;
}

JNIEXPORT jlongArray JNICALL Java_com_example_arkmobile_importing_NativeMarkerFs_nativeFstatatBytes(
        JNIEnv *env, jobject thiz, jint dirfd, jbyteArray name, jboolean follow) {
    struct stat st;
    char buf[PATH_MAX];
    int copied;
    int flags;
    int rc;
    (void) thiz;
    copied = copy_component(env, name, buf, sizeof(buf));
    if (copied != 0) return stat_array(env, copied, KIND_NONE, 0, 0);
    flags = follow ? 0 : AT_SYMLINK_NOFOLLOW;
    do {
        rc = fstatat(dirfd, buf, &st, flags);
    } while (rc < 0 && errno == EINTR);
    if (rc < 0) {
        int saved = errno;
        return stat_array(env, saved, KIND_NONE, 0, 0);
    }
    return stat_array(env, 0, kind_of(st.st_mode), (jlong) st.st_dev, (jlong) st.st_ino);
}

JNIEXPORT jint JNICALL Java_com_example_arkmobile_importing_NativeMarkerFs_nativeOpenDirBytes(
        JNIEnv *env, jobject thiz, jint dirfd, jbyteArray name) {
    char buf[PATH_MAX];
    int copied;
    int fd;
    (void) thiz;
    copied = copy_component(env, name, buf, sizeof(buf));
    if (copied != 0) return -copied;
    fd = open_dir_at(dirfd, buf);
    if (fd < 0) {
        int saved = errno;
        return -saved;
    }
    return fd;
}

JNIEXPORT jint JNICALL Java_com_example_arkmobile_importing_NativeMarkerFs_nativeOpenRegular(
        JNIEnv *env, jobject thiz, jint dirfd, jbyteArray name) {
    char buf[PATH_MAX];
    int copied;
    int fd;
    (void) thiz;
    copied = copy_component(env, name, buf, sizeof(buf));
    if (copied != 0) return -copied;
    do {
        fd = openat(dirfd, buf, O_RDONLY | O_NOFOLLOW | O_CLOEXEC);
    } while (fd < 0 && errno == EINTR);
    if (fd < 0) {
        int saved = errno;
        return -saved;
    }
    return fd;
}

JNIEXPORT jbyteArray JNICALL Java_com_example_arkmobile_importing_NativeMarkerFs_nativeRead(
        JNIEnv *env, jobject thiz, jint fd, jint max, jintArray errno_out) {
    char buf[8192];
    ssize_t n;
    jint want;
    jbyteArray bytes;
    (void) thiz;
    if (errno_out == NULL || (*env)->GetArrayLength(env, errno_out) < 1) return NULL;
    want = max;
    if (want <= 0 || want > (jint) sizeof(buf)) want = (jint) sizeof(buf);
    do {
        n = read(fd, buf, (size_t) want);
    } while (n < 0 && errno == EINTR);
    if (n < 0) {
        int saved = errno;
        set_errno(env, errno_out, saved);
        return NULL;
    }
    set_errno(env, errno_out, 0);
    bytes = (*env)->NewByteArray(env, (jsize) n);
    if (bytes == NULL) return NULL;
    if (n > 0) {
        (*env)->SetByteArrayRegion(env, bytes, 0, (jsize) n, (const jbyte *) buf);
    }
    return bytes;
}

struct collected_name {
    jbyte *bytes;
    jsize len;
};

static void free_names(struct collected_name *items, size_t count) {
    size_t i;
    for (i = 0; i < count; i++) free(items[i].bytes);
    free(items);
}

#ifndef __NR_getdents64
#error "getdents64 syscall number is unavailable"
#endif

/*
 * linux_dirent64: d_ino 8, d_off 8, d_reclen 2, d_type 1, then d_name.
 * The header is 19 bytes. A failed record discards every name already collected.
 * getdents64 is not a snapshot of the directory.
 */
JNIEXPORT jobjectArray JNICALL Java_com_example_arkmobile_importing_NativeMarkerFs_nativeGetdents(
        JNIEnv *env, jobject thiz, jint dirfd, jlong expect_dev, jlong expect_ino, jintArray errno_out) {
    struct stat st;
    struct collected_name *items = NULL;
    size_t count = 0;
    size_t cap = 0;
    unsigned char buf[8192];
    int rc;
    int saved = EIO;
    jclass array_class;
    jobjectArray result;
    size_t i;
    (void) thiz;
    if (errno_out == NULL || (*env)->GetArrayLength(env, errno_out) < 1) return NULL;
    do {
        rc = fstat(dirfd, &st);
    } while (rc < 0 && errno == EINTR);
    if (rc < 0) {
        saved = errno;
        goto fail;
    }
    if (!S_ISDIR(st.st_mode) || (jlong) st.st_dev != expect_dev || (jlong) st.st_ino != expect_ino) {
        saved = EIO;
        goto fail;
    }
    for (;;) {
        int n;
        int offset = 0;
        do {
            n = (int) syscall(__NR_getdents64, dirfd, buf, sizeof(buf));
        } while (n < 0 && errno == EINTR);
        if (n < 0) {
            saved = errno;
            goto fail;
        }
        if (n == 0) break;
        while (offset < n) {
            int remaining = n - offset;
            uint16_t reclen;
            const unsigned char *name;
            int name_cap;
            int namelen;
            int found = 0;
            struct collected_name *grown;
            jbyte *copy;
            if (remaining < 19) {
                saved = EIO;
                goto fail;
            }
            memcpy(&reclen, buf + offset + 16, sizeof(reclen));
            if (reclen < 19 || (int) reclen > remaining) {
                saved = EIO;
                goto fail;
            }
            name = buf + offset + 19;
            name_cap = (int) reclen - 19;
            namelen = 0;
            for (; namelen < name_cap; namelen++) {
                if (name[namelen] == 0) {
                    found = 1;
                    break;
                }
            }
            if (!found || namelen == 0) {
                saved = EIO;
                goto fail;
            }
            for (i = 0; i < (size_t) namelen; i++) {
                if (name[i] == '/' || name[i] == '\\') {
                    saved = EIO;
                    goto fail;
                }
            }
            offset += (int) reclen;
            if ((namelen == 1 && name[0] == '.') ||
                (namelen == 2 && name[0] == '.' && name[1] == '.')) {
                continue;
            }
            if (count == cap) {
                size_t next = cap == 0 ? 32 : cap * 2;
                grown = realloc(items, next * sizeof(*items));
                if (grown == NULL) {
                    saved = EIO;
                    goto fail;
                }
                items = grown;
                cap = next;
            }
            copy = malloc((size_t) namelen);
            if (copy == NULL) {
                saved = EIO;
                goto fail;
            }
            memcpy(copy, name, (size_t) namelen);
            items[count].bytes = copy;
            items[count].len = (jsize) namelen;
            count++;
        }
    }
    array_class = (*env)->FindClass(env, "[B");
    if (array_class == NULL) {
        free_names(items, count);
        return NULL;
    }
    result = (*env)->NewObjectArray(env, (jsize) count, array_class, NULL);
    (*env)->DeleteLocalRef(env, array_class);
    if (result == NULL) {
        free_names(items, count);
        return NULL;
    }
    for (i = 0; i < count; i++) {
        jbyteArray one = (*env)->NewByteArray(env, items[i].len);
        if (one == NULL) {
            free_names(items, count);
            return NULL;
        }
        (*env)->SetByteArrayRegion(env, one, 0, items[i].len, items[i].bytes);
        (*env)->SetObjectArrayElement(env, result, (jsize) i, one);
        (*env)->DeleteLocalRef(env, one);
        if ((*env)->ExceptionCheck(env)) {
            free_names(items, count);
            return NULL;
        }
    }
    free_names(items, count);
    set_errno(env, errno_out, 0);
    return result;
fail:
    free_names(items, count);
    set_errno(env, errno_out, saved);
    return NULL;
}
