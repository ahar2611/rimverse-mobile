#pragma once
#include <stdio.h>
#define ANDROID_LOG_INFO 4
#define __android_log_print(level, tag, ...) (getenv("SAY") ? (printf("  %s: ", tag), printf(__VA_ARGS__), printf("\n")) : 0)
