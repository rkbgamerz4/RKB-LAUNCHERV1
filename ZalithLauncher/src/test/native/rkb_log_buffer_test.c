#define _POSIX_C_SOURCE 200809L
#include "rkb_log_buffer.h"
#include "rkb_log_sync.h"

#include <stdio.h>
#include <string.h>

static int failures;

#define CHECK(condition, message) do { \
    if (!(condition)) { \
        fprintf(stderr, "FAIL: %s (line %d)\n", message, __LINE__); \
        failures++; \
    } \
} while (0)

static void test_partial_read_is_terminated_at_its_length(void) {
    char buffer[16];
    memset(buffer, 'x', sizeof(buffer));
    memcpy(buffer, "partial", 7);

    CHECK(rkb_log_buffer_terminate(buffer, 7, sizeof(buffer)), "partial read accepted");
    CHECK(buffer[7] == '\0', "terminator follows the bytes read");
    CHECK(strcmp(buffer, "partial") == 0, "partial chunk is a valid C string");
}

static void test_filter_still_rejects_a_complete_marker_in_the_read(void) {
    char buffer[32];
    memcpy(buffer, "Session ID is", 13);
    CHECK(rkb_log_buffer_terminate(buffer, 13, sizeof(buffer)), "marker chunk is terminated");
    CHECK(rkb_log_buffer_has_session_id(buffer), "complete marker in current read remains filtered");
}

static void test_filter_does_not_scan_past_the_read_boundary(void) {
    char buffer[32];
    memcpy(buffer, "message", 7);
    memcpy(buffer + 7, "Session ID is", 13);
    CHECK(rkb_log_buffer_terminate(buffer, 7, sizeof(buffer)), "partial log chunk is terminated");
    CHECK(!rkb_log_buffer_has_session_id(buffer), "marker beyond current read is not inspected");
}

static void test_empty_chunk_and_null_buffer(void) {
    char buffer[4] = { 'x', 'x', 'x', 'x' };

    CHECK(rkb_log_buffer_terminate(buffer, 0, sizeof(buffer)), "empty chunk can be terminated");
    CHECK(buffer[0] == '\0', "empty chunk becomes an empty string");
    CHECK(!rkb_log_buffer_terminate(NULL, 0, sizeof(buffer)), "null buffer is rejected");
}

static void test_maximum_read_uses_the_reserved_terminator_byte(void) {
    char buffer[2050];
    memset(buffer, 'a', sizeof(buffer));

    CHECK(rkb_log_buffer_terminate(buffer, sizeof(buffer) - 1, sizeof(buffer)), "maximum read accepted");
    CHECK(buffer[sizeof(buffer) - 1] == '\0', "maximum read terminates at final in-bounds byte");
}

static void test_capacity_length_is_rejected_without_writing(void) {
    char buffer[8];
    memset(buffer, 'b', sizeof(buffer));

    CHECK(!rkb_log_buffer_terminate(buffer, sizeof(buffer), sizeof(buffer)), "out-of-range length rejected");
    for (size_t i = 0; i < sizeof(buffer); i++) CHECK(buffer[i] == 'b', "rejected input remains untouched");
}

static void test_sync_queue(void) {
    RkbLogSync queue = RKB_LOG_SYNC_INIT;
    FILE *log = tmpfile();
    CHECK(log != NULL, "temporary log created");
    if (!log) return;
    int original = fileno(log);
    CHECK(!rkb_log_sync_request(&queue, -1), "invalid descriptor requires fallback");
    CHECK(rkb_log_sync_request(&queue, original), "first request queued");
    int first = queue.pending;
    CHECK(rkb_log_sync_request(&queue, original), "second request queued");
    CHECK(fcntl(first, F_GETFD) == -1, "superseded descriptor released");
    int pending = queue.pending;
    fclose(log);
    CHECK(fcntl(pending, F_GETFD) == FD_CLOEXEC, "queued descriptor survives rotation");
    pthread_t worker;
    int result = pthread_create(&worker, NULL, rkb_log_sync_worker, &queue);
    CHECK(result == 0, "sync worker started");
    if (result != 0) return;
    rkb_log_sync_stop(&queue, worker);
    CHECK(queue.pending == -1 && fcntl(pending, F_GETFD) == -1, "shutdown drains pending sync");
}

int main(void) {
    test_sync_queue();
    test_partial_read_is_terminated_at_its_length();
    test_filter_still_rejects_a_complete_marker_in_the_read();
    test_filter_does_not_scan_past_the_read_boundary();
    test_empty_chunk_and_null_buffer();
    test_maximum_read_uses_the_reserved_terminator_byte();
    test_capacity_length_is_rejected_without_writing();
    if (failures != 0) {
        fprintf(stderr, "%d check(s) failed\n", failures);
        return 1;
    }
    puts("all native log-buffer tests passed");
    return 0;
}
