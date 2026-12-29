// "Which mod is slow": see clrwatch.c.
#pragma once

// Asks .NET which library the code at an address belongs to: its name without ".dll" goes into the buffer,
// the return value is its length, -1 = no compiled C# there (tools/dotnet-runtime/patches/0007).
typedef int (*rd_watch_library_fn)(const void* address, char* name, int size);

// Called by clrhost.c once .NET's own library is open. NULL = this .NET can't tell, so nothing can be watched.
void rd_watch_set_names(rd_watch_library_fn names);
