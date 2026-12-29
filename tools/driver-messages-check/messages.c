// The driver's messages on their way to the engine (vulkan_wrapper.c), with a made-up driver: two messengers with
// a function each, as the engine makes them where the driver reports address bindings. See check.sh.
#define _GNU_SOURCE
#include "../../app/src/main/cpp/vulkan_wrapper/vulkan_wrapper.c"
uint64_t rd_bc_transcode(const RdBcRegion* regions, uint32_t count, int astc) { return 0; }

#define T(n) VK_DEBUG_UTILS_MESSAGE_TYPE_##n##_BIT_EXT
#define S(n) VK_DEBUG_UTILS_MESSAGE_SEVERITY_##n##_BIT_EXT
static VkDebugUtilsMessengerCreateInfoEXT made[MSG_LISTENERS + 2];
static int count, got[3], bad;
static VkResult VKAPI_CALL driver_create(VkInstance i, const VkDebugUtilsMessengerCreateInfoEXT* c, const VkAllocationCallbacks* a, VkDebugUtilsMessengerEXT* o) {
    made[count++] = *c; return VK_SUCCESS;
}
static VkBool32 heard(int who, void* user) { got[who]++; if (user != &got[who]) { puts("WRONG: another messenger's data"); bad++; } return VK_FALSE; }
static VkBool32 VKAPI_CALL on_binding(VkDebugUtilsMessageSeverityFlagBitsEXT s, VkDebugUtilsMessageTypeFlagsEXT t, const VkDebugUtilsMessengerCallbackDataEXT* d, void* u) { return heard(0, u); }
static VkBool32 VKAPI_CALL on_general(VkDebugUtilsMessageSeverityFlagBitsEXT s, VkDebugUtilsMessageTypeFlagsEXT t, const VkDebugUtilsMessengerCallbackDataEXT* d, void* u) { return heard(1, u); }
static VkBool32 VKAPI_CALL on_more(VkDebugUtilsMessageSeverityFlagBitsEXT s, VkDebugUtilsMessageTypeFlagsEXT t, const VkDebugUtilsMessengerCallbackDataEXT* d, void* u) { return heard(2, u); }
static void send(int to, int severity, int type, const char* text) {
    VkDebugUtilsMessengerCallbackDataEXT d = { VK_STRUCTURE_TYPE_DEBUG_UTILS_MESSENGER_CALLBACK_DATA_EXT, .pMessage = text };
    made[to].pfnUserCallback(severity, type, &d, made[to].pUserData);
}
static void want(const char* what, int a, int b, int c) {
    int ok = got[0] == a && got[1] == b && got[2] == c;
    printf("%s %s: %d %d %d\n", ok ? "ok   " : "WRONG", what, got[0], got[1], got[2]); bad += !ok; memset(got, 0, sizeof got);
}

int main(void) {
    PFN_vkCreateDebugUtilsMessengerEXT create = (PFN_vkCreateDebugUtilsMessengerEXT)hook("vkCreateDebugUtilsMessengerEXT", (PFN_vkVoidFunction)driver_create);
    VkDebugUtilsMessengerEXT m;
    VkDebugUtilsMessengerCreateInfoEXT binding = { VK_STRUCTURE_TYPE_DEBUG_UTILS_MESSENGER_CREATE_INFO_EXT, .messageType = T(DEVICE_ADDRESS_BINDING), .pfnUserCallback = on_binding, .pUserData = &got[0] };
    VkDebugUtilsMessengerCreateInfoEXT general = { VK_STRUCTURE_TYPE_DEBUG_UTILS_MESSENGER_CREATE_INFO_EXT, .messageType = T(GENERAL) | T(VALIDATION) | T(PERFORMANCE), .pfnUserCallback = on_general, .pUserData = &got[1] };
    create(NULL, &binding, NULL, &m); create(NULL, &general, NULL, &m);
    for (int i = 0; i < 1000; i++) send(0, S(INFO), T(DEVICE_ADDRESS_BINDING), i % 2 ? NULL : "bound");
    want("every address binding, to its own function", 1000, 0, 0);
    for (int i = 0; i < 1000; i++) send(1, S(WARNING), T(PERFORMANCE), "a hint for every picture");
    want("the same hint three times", 0, 3, 0);
    for (int i = 0; i < 500; i++) { char t[40]; snprintf(t, sizeof t, "error number %d", i); send(1, S(ERROR), T(VALIDATION), t); }
    want("new errors also when the list is full", 0, 163, 0);
    VkDebugUtilsMessengerCreateInfoEXT more = general; more.pfnUserCallback = on_more; more.pUserData = &got[2];
    while (count < MSG_LISTENERS + 2) create(NULL, &more, NULL, &m);
    for (int i = 0; i < 1000; i++) send(MSG_LISTENERS + 1, S(WARNING), T(PERFORMANCE), "a hint for every picture");
    want("more messengers than places: untouched", 0, 0, 1000);
    puts(bad ? "BAD" : "good");
    return bad != 0;
}
