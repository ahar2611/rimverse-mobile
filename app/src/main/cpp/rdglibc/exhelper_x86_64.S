// librdexhelper.so for x86_64 emulator builds: the same three entry points as exhelper_arm64.S, with
// MonoMod's x86_64 convention (its glibc build, exhelper_linux_x86_64.so): the real target comes in
// rax, the target's own arguments in rdi/rsi/rdx/rcx/r8/r9 untouched. rd_eh_personality (exhelper.c)
// hands the landing pad the exception in DWARF register 0, which is rax here.

    .text

// void** eh_get_exception_ptr(void): the calling thread's slot. Keeps every argument register and
// r10/r11 (the callers below hold values in r11 across it).
    .globl  eh_get_exception_ptr
    .type   eh_get_exception_ptr, @function
    .p2align 4
eh_get_exception_ptr:
.Lget_slot:
    .cfi_startproc
    pushq   %rbp
    .cfi_def_cfa_offset 16
    .cfi_offset %rbp, -16
    movq    %rsp, %rbp
    .cfi_def_cfa_register %rbp
    pushq   %rdi
    pushq   %rsi
    pushq   %rdx
    pushq   %rcx
    pushq   %r8
    pushq   %r9
    pushq   %r10
    pushq   %r11
    call    rd_eh_slot
    popq    %r11
    popq    %r10
    popq    %r9
    popq    %r8
    popq    %rcx
    popq    %rdx
    popq    %rsi
    popq    %rdi
    popq    %rbp
    .cfi_def_cfa %rsp, 8
    ret
    .cfi_endproc
    .size   eh_get_exception_ptr, . - eh_get_exception_ptr

// Managed code calling native code (rax). A native exception unwinding out of the call lands in
// .Lm2n_catch (rd_eh_personality + the LSDA below): it is kept in the slot and 0 is returned.
    .globl  eh_managed_to_native
    .type   eh_managed_to_native, @function
    .p2align 4
eh_managed_to_native:
    .cfi_startproc
    .cfi_personality 0x1b, rd_eh_personality
    .cfi_lsda 0x1b, .Lm2n_lsda
    pushq   %rbp
    .cfi_def_cfa_offset 16
    .cfi_offset %rbp, -16
    movq    %rsp, %rbp
    .cfi_def_cfa_register %rbp
    call    *%rax
    popq    %rbp
    .cfi_remember_state
    .cfi_def_cfa %rsp, 8
    ret
    .cfi_restore_state
.Lm2n_catch:                            // rbp and rsp are as at the call (the unwinder restored them)
    movq    %rax, %r11
    call    .Lget_slot
    movq    %r11, (%rax)
    xorl    %eax, %eax
    popq    %rbp
    .cfi_def_cfa %rsp, 8
    ret
    .cfi_endproc
    .size   eh_managed_to_native, . - eh_managed_to_native

// Native code calling managed code (rax). The slot is cleared first; a native exception managed code
// brought back (caught in eh_managed_to_native further down) is raised again from here.
    .globl  eh_native_to_managed
    .type   eh_native_to_managed, @function
    .p2align 4
eh_native_to_managed:
    .cfi_startproc
    pushq   %rbp
    .cfi_def_cfa_offset 16
    .cfi_offset %rbp, -16
    movq    %rsp, %rbp
    .cfi_def_cfa_register %rbp
    pushq   %rbx
    .cfi_offset %rbx, -24
    pushq   %r12
    .cfi_offset %r12, -32
    movq    %rax, %rbx
    call    .Lget_slot
    movq    $0, (%rax)
    movq    %rbx, %rax
    call    *%rax
    movq    %rax, %r12
    call    .Lget_slot
    movq    (%rax), %rdi
    testq   %rdi, %rdi
    jnz     1f
    movq    %r12, %rax
    popq    %r12
    popq    %rbx
    popq    %rbp
    .cfi_def_cfa %rsp, 8
    ret
    .cfi_def_cfa %rbp, 16
1:  call    _Unwind_RaiseException@PLT  // returns only if nothing catches it
    ud2
    .cfi_endproc
    .size   eh_native_to_managed, . - eh_native_to_managed

    .section .rodata, "a", @progbits
    .p2align 2
.Lm2n_lsda:
    .long   .Lm2n_catch - .

    .section .note.GNU-stack, "", @progbits
