// Checks that our libimgui.so keeps one copy of a font file, however many fonts are made from it (ImSharedFontFile in
// imgui_draw.cpp): two atlases, fonts with fallbacks behind them, made and removed 3,000 times in random order, the way
// the game does it (it keeps its files and may move them). Wrong is: more than one copy of a file, a file that is gone
// while a font still uses it, other data than the file, memory left over. With RIMVERSE_FONT_FOLDER set to the folder the
// three files are in they count as the phone's own: then there must be no copy at all, only the files themselves. With
// FONTS_LAST=1 the three come mapped and announced, as from our mod: they must be used at exactly that place.
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <fcntl.h>
#include <sys/mman.h>
#include <map>
#include <vector>
#include "imgui.h"
#include "imgui_internal.h"

#define NEED(x) do { if (!(x)) { printf("WRONG: %s (line %d)\n", #x, __LINE__); exit(1); } } while (0)

extern "C" void rimverse_lasting_font_file(const void* data, int size);

static std::map<void*, size_t> g_held;
static size_t g_bytes, g_big, g_size[3];   // g_big: only pieces as big as one of the files
static bool file(size_t n) { return n == g_size[0] || n == g_size[1] || n == g_size[2]; }
static void* take(size_t n, void*) { void* p = malloc(n); g_held[p] = n; g_bytes += n; if (file(n)) g_big += n; return p; }
static void drop(void* p, void*) {
    if (!p) return;
    auto it = g_held.find(p);
    NEED(it != g_held.end());
    g_bytes -= it->second;
    if (file(it->second)) g_big -= it->second;
    g_held.erase(it);
    free(p);
}
static std::vector<char> load(const char* path) {
    FILE* f = fopen(path, "rb");
    NEED(f);
    std::vector<char> d;
    char b[65536];
    size_t n;
    while ((n = fread(b, 1, sizeof b, f)) > 0) d.insert(d.end(), b, b + n);
    fclose(f);
    return d;
}

// How many of the three files are in our memory as files
static int mapped(char** paths) {
    int n = 0;
    std::vector<char> maps = load("/proc/self/maps");
    maps.push_back(0);
    for (int k = 1; k < 4; k++) for (const char* at = maps.data(); (at = strstr(at, paths[k])); at++) n++;
    return n;
}

int main(int argc, char** argv) {
    const bool last = getenv("FONTS_LAST") != nullptr, phone = last || getenv("RIMVERSE_FONT_FOLDER") != nullptr;
    NEED(argc == 4);
    std::vector<char> files[3] = { load(argv[1]), load(argv[2]), load(argv[3]) };
    size_t all = 0;
    for (int k = 0; k < 3; k++) { NEED(files[k].size() > 100000); all += g_size[k] = files[k].size(); }
    void* place[3] = {};
    for (int k = 0; last && k < 3; k++) {
        place[k] = mmap(nullptr, files[k].size(), PROT_READ, MAP_SHARED, open(argv[k + 1], O_RDONLY), 0);
        NEED(place[k] != MAP_FAILED);
        rimverse_lasting_font_file(place[k], (int)files[k].size());
    }
    ImGui::SetAllocatorFunctions(take, drop);
    ImGuiContext* c = ImGui::CreateContext();
    {
        ImFontAtlas* atlas[2] = { IM_NEW(ImFontAtlas)(), IM_NEW(ImFontAtlas)() };
        atlas[0]->TexMinWidth = atlas[1]->TexMinWidth = 64;
        std::vector<ImFont*> fonts[2];
        const size_t before = g_big;
        size_t most = 0;
        srand(7);
        for (int step = 0; step < 3000; step++) {
            const int a = rand() % 2;
            if (fonts[a].size() > 12 || (!fonts[a].empty() && rand() % 2)) {
                const int k = rand() % (int)fonts[a].size();
                atlas[a]->RemoveFont(fonts[a][k]);
                fonts[a].erase(fonts[a].begin() + k);
            } else {
                ImFont* made = nullptr;
                for (int k = 0; k < 3; k++) {
                    std::vector<char> moved = files[k];   // gone again after the call: only the atlas may keep it
                    ImFontConfig cfg;
                    cfg.FontDataOwnedByAtlas = false;
                    cfg.MergeMode = k > 0;
                    ImFont* f = atlas[a]->AddFontFromMemoryTTF(last ? place[k] : moved.data(), (int)moved.size(), 12.0f + rand() % 20, &cfg);
                    NEED(f && (k == 0 || f == made));
                    made = f;
                }
                fonts[a].push_back(made);
            }
            const bool any = !fonts[0].empty() || !fonts[1].empty();
            for (auto& list : fonts) for (ImFont* f : list) for (ImFontConfig* s : f->Sources) {
                size_t k = 0;
                while (k < 3 && (size_t)s->FontDataSize != files[k].size()) k++;
                NEED(k < 3 && (!last || s->FontData == place[k]) && g_held.count(s->FontData) == !phone && (step % 50 || !memcmp(s->FontData, files[k].data(), files[k].size())));
            }
            if (g_big - before > most) most = g_big - before;
            NEED(any || g_big == before);
            if (step % 50 == 0) NEED(mapped(argv) == (last || (phone && any) ? 3 : 0));
        }
        printf("%zu kB of font files, at most %zu kB held for up to 26 fonts\n", all >> 10, most >> 10);
        NEED(most == (phone ? 0 : all));
        for (auto* a : atlas) IM_DELETE(a);   // with fonts still in it
        NEED(g_big == before && mapped(argv) == (last ? 3 : 0));
    }
    ImGui::DestroyContext(c);
    NEED(g_held.empty() && !g_bytes);
    puts("good");
}
