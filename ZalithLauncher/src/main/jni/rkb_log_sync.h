#ifndef RKB_LOG_SYNC_H
#define RKB_LOG_SYNC_H

#include <fcntl.h>
#include <pthread.h>
#include <stdbool.h>
#include <unistd.h>

typedef struct {
    pthread_mutex_t mutex;
    pthread_cond_t ready;
    int pending;
    bool stopping;
} RkbLogSync;

#define RKB_LOG_SYNC_INIT { PTHREAD_MUTEX_INITIALIZER, PTHREAD_COND_INITIALIZER, -1, false }

static inline void *rkb_log_sync_worker(void *context) {
    RkbLogSync *queue = context;
    pthread_mutex_lock(&queue->mutex);
    for (;;) {
        while (queue->pending == -1 && !queue->stopping)
            pthread_cond_wait(&queue->ready, &queue->mutex);
        if (queue->pending == -1) break;
        int descriptor = queue->pending;
        queue->pending = -1;
        pthread_mutex_unlock(&queue->mutex);
        (void) fdatasync(descriptor);
        close(descriptor);
        pthread_mutex_lock(&queue->mutex);
    }
    pthread_mutex_unlock(&queue->mutex);
    return NULL;
}

static inline bool rkb_log_sync_request(RkbLogSync *queue, int descriptor) {
    int copy = fcntl(descriptor, F_DUPFD_CLOEXEC, 0);
    if (copy == -1) return false;
    pthread_mutex_lock(&queue->mutex);
    int previous = queue->pending;
    queue->pending = copy;
    pthread_cond_signal(&queue->ready);
    pthread_mutex_unlock(&queue->mutex);
    if (previous != -1) close(previous);
    return true;
}

static inline void rkb_log_sync_stop(RkbLogSync *queue, pthread_t worker) {
    pthread_mutex_lock(&queue->mutex);
    queue->stopping = true;
    pthread_cond_signal(&queue->ready);
    pthread_mutex_unlock(&queue->mutex);
    pthread_join(worker, NULL);
    pthread_cond_destroy(&queue->ready);
    pthread_mutex_destroy(&queue->mutex);
}

#endif
