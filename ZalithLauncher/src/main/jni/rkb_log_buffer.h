#ifndef RKB_LOG_BUFFER_H
#define RKB_LOG_BUFFER_H

#include <stdbool.h>
#include <stddef.h>
#include <string.h>

/* Terminate one positive read() chunk before string APIs inspect it. */
static inline bool rkb_log_buffer_terminate(char *buffer, size_t bytes_read, size_t capacity) {
    if (buffer == NULL || bytes_read >= capacity) return false;
    buffer[bytes_read] = '\0';
    return true;
}

/* [buffer] must have been terminated at the current read length first. */
static inline bool rkb_log_buffer_has_session_id(const char *buffer) {
    return buffer != NULL && strstr(buffer, "Session ID is") != NULL;
}

#endif
