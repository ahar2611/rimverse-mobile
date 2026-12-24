// refuse <program> [args]: runs it with sched_setaffinity refused (EPERM), as some phones' kernels do.
#define _GNU_SOURCE
#include <errno.h>
#include <linux/filter.h>
#include <linux/seccomp.h>
#include <sched.h>
#include <stddef.h>
#include <stdio.h>
#include <string.h>
#include <sys/prctl.h>
#include <sys/syscall.h>
#include <unistd.h>
int main(int argc, char** argv) {
    struct sock_filter f[] = {
        BPF_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, nr)),
        BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, __NR_sched_setaffinity, 0, 1),
        BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ERRNO | EPERM),
        BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ALLOW),
    };
    struct sock_fprog p = { sizeof f / sizeof *f, f };
    if (argc < 2) return 92;
    if (prctl(PR_SET_NO_NEW_PRIVS, 1, 0, 0, 0) || prctl(PR_SET_SECCOMP, SECCOMP_MODE_FILTER, &p)) { perror("seccomp"); return 90; }
    cpu_set_t s;
    CPU_ZERO(&s);
    int g = sched_getaffinity(0, sizeof s, &s), r = sched_setaffinity(0, sizeof s, &s);
    printf("getaffinity %d, setaffinity %d: %s\n", g, r, r ? strerror(errno) : "allowed");
    fflush(stdout);
    execv(argv[1], argv + 1);
    perror(argv[1]);
    return 91;
}
