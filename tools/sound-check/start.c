// Does the sound start when the phone has changed how the game's thread is scheduled? Some phones (Xiaomi, Motorola) put
// SCHED_RESET_ON_FORK on it. miniaudio asks for that number and hands it to its own threads, Android refuses it, and the
// game ended at its start: "miniaudio failed to initialize (-2)".
#include "../../app/src/main/cpp/waylithaudio/waylithaudio.c"
#include <errno.h>
#include <sched.h>
#include <stdio.h>
#undef pthread_create

// Android's C library takes any priority into the attributes and refuses the thread instead; this computer's does it the
// other way round. So the two calls come by here (check.sh, --wrap).
static const pthread_attr_t* g_refused;
int __real_pthread_create(pthread_t* t, const pthread_attr_t* a, void* (*run)(void*), void* arg);
int __real_pthread_attr_setschedparam(pthread_attr_t* a, const struct sched_param* p);
int __wrap_pthread_attr_setschedparam(pthread_attr_t* a, const struct sched_param* p) {
    g_refused = __real_pthread_attr_setschedparam(a, p) == 0 ? NULL : a;
    return 0;
}
int __wrap_pthread_create(pthread_t* t, const pthread_attr_t* a, void* (*run)(void*), void* arg) {
    if (a && a == g_refused) { g_refused = NULL; return EINVAL; }
    return __real_pthread_create(t, a, run, arg);
}

static int start(const char* what, int policy, int priority) {
    struct sched_param p = { .sched_priority = priority };
    if (sched_setscheduler(0, policy, &p) != 0) { printf("  %-46s can't be tried here\n", what); return 0; }
    int r = wa_init(48000, 2, 0), ok = r == 0;
    printf("  %-46s %s (%d)\n", what, ok ? "good" : "NO SOUND, THE GAME ENDS", r);
    if (ok) wa_shutdown();
    return !ok;
}

int main(void) {
    int bad = start("an ordinary thread", SCHED_OTHER, 0);
    bad |= start("ordinary, the mark on it", SCHED_OTHER | SCHED_RESET_ON_FORK, 0);
    bad |= start("goes first", SCHED_FIFO, 1);
    bad |= start("goes first, the mark on it", SCHED_FIFO | SCHED_RESET_ON_FORK, 1);
    puts(bad ? "WRONG" : "good");
    return bad;
}
