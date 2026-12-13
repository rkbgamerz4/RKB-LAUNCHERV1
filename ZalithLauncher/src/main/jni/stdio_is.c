#include <jni.h>
#include <sys/types.h>
#include <stdbool.h>
#include <unistd.h>
#include <pthread.h>
#include <stdio.h>
#include <fcntl.h>
#include <string.h>
#include <errno.h>
#include <stdlib.h>
#include <stdint.h>
#include <time.h>
#include <environ/environ.h>

#include "stdio_is.h"
#include "rkb_log_buffer.h"
#include "rkb_log_sync.h"

//
// Created by maks on 17.02.21.
//

static volatile jobject exitTrap_ctx;
static volatile jclass exitTrap_exitClass;
static volatile jmethodID exitTrap_exitMethod;
static JavaVM *exitTrap_jvm;

static int pfd[2];
static pthread_t logger;
static jmethodID logger_onEventLogged;
static volatile jobject logListener = NULL;
static int latestlog_fd = -1;
static pthread_mutex_t log_fd_mutex = PTHREAD_MUTEX_INITIALIZER;
static pthread_mutex_t logger_start_mutex = PTHREAD_MUTEX_INITIALIZER;
static bool logger_started = false;

static uint64_t monotonic_ms(void) {
    struct timespec ts;
    if (clock_gettime(CLOCK_MONOTONIC, &ts) != 0) return 0;
    return (uint64_t) ts.tv_sec * 1000u + (uint64_t) ts.tv_nsec / 1000000u;
}

static bool recordBuffer(char* buf, ssize_t len) {
    if (rkb_log_buffer_has_session_id(buf)) return false;
    pthread_mutex_lock(&log_fd_mutex);
    if (latestlog_fd != -1) {
        /* write() reaches the page cache; syncing every pipe chunk blocks its producer on storage. */
        (void) write(latestlog_fd, buf, (size_t) len);
    }
    pthread_mutex_unlock(&log_fd_mutex);
    return true;
}

static void *logger_thread() {
    JNIEnv *env;
    jstring writeString;

    JavaVM* dvm = pojav_environ->dalvikJavaVMPtr;
    (*dvm)->AttachCurrentThread(dvm, &env, NULL);

    ssize_t  rsize;
    char buf[2050];
    RkbLogSync sync_queue = RKB_LOG_SYNC_INIT;
    pthread_t sync_worker;
    bool async_sync = pthread_create(&sync_worker, NULL, rkb_log_sync_worker, &sync_queue) == 0;
    uint64_t last_sync_ms = monotonic_ms();

    while ((rsize = read(pfd[0], buf, sizeof(buf)-1)) > 0)
    {
        if (!rkb_log_buffer_terminate(buf, (size_t) rsize, sizeof(buf))) continue;
        bool shouldRecordString = recordBuffer(buf, rsize); //record with newline int latestlog
        if (buf[rsize-1]=='\n')
        {
            rsize=rsize-1; //truncate
        }
        buf[rsize]=0x00;
        if (shouldRecordString && logListener != NULL)
        {
            writeString = (*env)->NewStringUTF(env, buf); //send to app without newline
            (*env)->CallVoidMethod(env, logListener, logger_onEventLogged, writeString);
            (*env)->DeleteLocalRef(env, writeString);
        }

        uint64_t now_ms = monotonic_ms();
        if (now_ms - last_sync_ms >= 1000) {
            last_sync_ms = now_ms;
            pthread_mutex_lock(&log_fd_mutex);
            if (latestlog_fd != -1 && (!async_sync || !rkb_log_sync_request(&sync_queue, latestlog_fd))) {
                (void) fdatasync(latestlog_fd);
            }
            pthread_mutex_unlock(&log_fd_mutex);
        }
    }
    if (async_sync) rkb_log_sync_stop(&sync_queue, sync_worker);
    pthread_mutex_lock(&log_fd_mutex);
    if (latestlog_fd != -1) (void) fdatasync(latestlog_fd);
    pthread_mutex_unlock(&log_fd_mutex);
    (*dvm)->DetachCurrentThread(dvm);
    return NULL;
}

JNIEXPORT void JNICALL
Java_com_movtery_zalithlauncher_bridge_LoggerBridge_start(JNIEnv *env, __attribute((unused)) jclass clazz, jstring logPath) {
    pthread_mutex_lock(&logger_start_mutex);
    if (logger_onEventLogged == NULL)
    {
        jclass eventLogListener = (*env)->FindClass(env, "com/movtery/zalithlauncher/bridge/LoggerBridge$EventLogListener");
        logger_onEventLogged = (*env)->GetMethodID(env, eventLogListener, "onEventLogged", "(Ljava/lang/String;)V");
    }

    jclass ioeClass = (*env)->FindClass(env, "java/io/IOException");

    /* Open the new log destination first; retain the single pipe reader across activity sessions. */
    const char* logFilePath = (*env)->GetStringUTFChars(env, logPath, NULL);
    int new_log_fd = open(logFilePath, O_WRONLY | O_TRUNC);

    if (new_log_fd == -1)
    {
        (*env)->ReleaseStringUTFChars(env, logPath, logFilePath);
        (*env)->ThrowNew(env, ioeClass, strerror(errno));
        pthread_mutex_unlock(&logger_start_mutex);
        return;
    }
    (*env)->ReleaseStringUTFChars(env, logPath, logFilePath);

    pthread_mutex_lock(&log_fd_mutex);
    if (latestlog_fd != -1) {
        (void) fdatasync(latestlog_fd);
        close(latestlog_fd);
    }
    latestlog_fd = new_log_fd;
    pthread_mutex_unlock(&log_fd_mutex);

    if (logger_started) {
        pthread_mutex_unlock(&logger_start_mutex);
        return;
    }

    setvbuf(stdout, 0, _IOLBF, 0); // make stdout line-buffered
    setvbuf(stderr, 0, _IONBF, 0); // make stderr unbuffered

    /* Create the pipe and redirect stdout/stderr once. Recreating it left old reader threads blocked. */
    if (pipe(pfd) != 0 || dup2(pfd[1], 1) < 0 || dup2(pfd[1], 2) < 0) {
        int error = errno;
        pthread_mutex_lock(&log_fd_mutex);
        close(latestlog_fd);
        latestlog_fd = -1;
        pthread_mutex_unlock(&log_fd_mutex);
        (*env)->ThrowNew(env, ioeClass, strerror(error));
        pthread_mutex_unlock(&logger_start_mutex);
        return;
    }
    close(pfd[1]);
    pfd[1] = -1;

    int result = pthread_create(&logger, 0, logger_thread, 0);
    if (result != 0) {
        (*env)->ThrowNew(env, ioeClass, strerror(result));
        pthread_mutex_unlock(&logger_start_mutex);
        return;
    }
    logger_started = true;
    pthread_detach(logger);
    pthread_mutex_unlock(&logger_start_mutex);
}

_Noreturn void nominal_exit(int code, bool is_signal) {
    JNIEnv *env;
    jint errorCode = (*exitTrap_jvm)->GetEnv(exitTrap_jvm, (void**)&env, JNI_VERSION_1_6);

    if (errorCode == JNI_EDETACHED)
        errorCode = (*exitTrap_jvm)->AttachCurrentThread(exitTrap_jvm, &env, NULL);

    if (errorCode != JNI_OK)
        killpg(getpgrp(), SIGTERM);

    (*env)->CallStaticVoidMethod(env, exitTrap_exitClass, exitTrap_exitMethod, code, is_signal);

    // Delete the reference, not gonna need 'em later anyway
    (*env)->DeleteGlobalRef(env, exitTrap_ctx);
    (*env)->DeleteGlobalRef(env, exitTrap_exitClass);

    // A hat trick, if you will
    // Call the Android System.exit() to perform Android's shutdown hooks and do a
    // fully clean exit.
    // After doing this, either of these will happen:
    // 1. Runtime calls exit() for real and it will be handled by ByteHook's recurse handler
    // and redirected back to the OS
    // 2. Zygote sends SIGTERM (no handling necessary, the process perishes)
    // 3. A different thread calls exit() and the hook will go through the exit_tripped path
    jclass systemClass = (*env)->FindClass(env,"java/lang/System");
    jmethodID exitMethod = (*env)->GetStaticMethodID(env, systemClass, "exit", "(I)V");
    (*env)->CallStaticVoidMethod(env, systemClass, exitMethod, 0);
    // System.exit() should not ever return, but the compiler doesn't know about that
    // so put a while loop here
    while(1) {}
}

JNIEXPORT void JNICALL Java_com_movtery_zalithlauncher_bridge_LoggerBridge_append(JNIEnv *env, __attribute((unused)) jclass clazz, jstring text) {
    jsize appendStringLength = (*env)->GetStringUTFLength(env, text);
    char newChars[appendStringLength+2];
    (*env)->GetStringUTFRegion(env, text, 0, (*env)->GetStringLength(env, text), newChars);
    newChars[appendStringLength] = '\n';
    newChars[appendStringLength+1] = 0;
    if (recordBuffer(newChars, appendStringLength+1) && logListener != NULL)
        (*env)->CallVoidMethod(env, logListener, logger_onEventLogged, text);
}

JNIEXPORT void JNICALL
Java_com_movtery_zalithlauncher_bridge_LoggerBridge_setListener(JNIEnv *env, __attribute((unused)) jclass clazz, jobject log_listener) {
    jobject logListenerLocal = logListener;

    if (log_listener == NULL) logListener = NULL;
    else logListener = (*env)->NewGlobalRef(env, log_listener);

    if (logListenerLocal != NULL && logListenerLocal != logListener)
        (*env)->DeleteGlobalRef(env, logListenerLocal);
}

JNIEXPORT void JNICALL
Java_com_movtery_zalithlauncher_bridge_ZLBridge_setupExitMethod(JNIEnv *env, jclass clazz,
                                                        jobject context) {
    exitTrap_ctx = (*env)->NewGlobalRef(env,context);
    (*env)->GetJavaVM(env,&exitTrap_jvm);
    exitTrap_exitClass = (*env)->NewGlobalRef(env,(*env)->FindClass(env,"com/movtery/zalithlauncher/bridge/ZLNativeInvoker"));
    exitTrap_exitMethod = (*env)->GetStaticMethodID(env, exitTrap_exitClass, "jvmExit", "(IZ)V");
}
