#pragma once
// The GPU work between a game's finished picture and the display: FSR 1 or GSR to bring it to size, and a picture halfway
// between two of the game's, from the optical flow engine of the Adreno or from ZeroFG. One thread uses it.
#define VK_USE_PLATFORM_ANDROID_KHR
#include <android/hardware_buffer.h>
#include <android/log.h>
#include <errno.h>
#include <fcntl.h>
#include <linux/sync_file.h>
#include <math.h>
#include <poll.h>
#include <stdint.h>
#include <string.h>
#include <sys/ioctl.h>
#include <unistd.h>
#include <vulkan/vulkan.h>
#include <zerofg/zerofg.h>

#include <initializer_list>
#include <memory>

#pragma clang diagnostic push
#pragma clang diagnostic ignored "-Wmissing-field-initializers"
namespace steamroid {
#define STAGE_LOG(...) __android_log_print(ANDROID_LOG_INFO, "SteamroidImage", __VA_ARGS__)
#define STAGE_TRY(call) \
    do { \
        VkResult result = (call); \
        if (result != VK_SUCCESS) { \
            STAGE_LOG("%s: %d", #call, result); \
            return false; \
        } \
    } while (0)

enum class Scaler { Android, Fsr1, Gsr };
// What makes the generated pictures.
enum class Engine { None, Adreno, ZeroFg };

namespace spirv {
static constexpr uint32_t quad[] =
#include "upscale.vert.inc"
    ;
static constexpr uint32_t easu[] =
#include "fsr_easu.frag.inc"
    ;
static constexpr uint32_t rcas[] =
#include "fsr_rcas.frag.inc"
    ;
static constexpr uint32_t gsr[] =
#include "gsr.frag.inc"
    ;
static constexpr uint32_t luma[] =
#include "flow_luma.comp.inc"
    ;
static constexpr uint32_t cut[] =
#include "flow_cut.comp.inc"
    ;
static constexpr uint32_t resolve[] =
#include "flow_resolve.comp.inc"
    ;
static constexpr uint32_t interpolate[] =
#include "flow_interpolate.comp.inc"
    ;
} // namespace spirv

struct StageImage {
    VkImage handle;
    VkDeviceMemory memory;
    VkImageView view;
    AHardwareBuffer *buffer;
};

struct ImageStage {
    static constexpr VkFormat kColour = VK_FORMAT_R8G8B8A8_UNORM;
    static constexpr VkFormat kVectors = VK_FORMAT_R16G16B16A16_SFLOAT;
    static constexpr VkFormat kZeroFg = VK_FORMAT_A2B10G10R10_UNORM_PACK32; // the one it writes without a copy
    static constexpr VkImageLayout kGeneral = VK_IMAGE_LAYOUT_GENERAL;
    static constexpr VkImageSubresourceRange kWhole = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};
    static constexpr unsigned kFlights = 4, kImports = 8, kBindings = 12;
    static constexpr uint64_t kPatience = 100000000;

    struct Flight {
        VkCommandPool pool;
        VkCommandBuffer cmd[3];
        VkFence fence;
        VkSemaphore wait[3], signal[3];
        bool busy;
        int ready;
        int64_t at;
    };

    struct Job {
        AHardwareBuffer *game;
        int ready; // stays the caller's
        StageImage *middle, *real;
        int middle_free, real_free; // stay the caller's
        float sharpness;
        bool keep; // for the next generated picture
    };

    // `consumed` is when the game may draw on its buffer again.
    struct Done {
        int consumed, middle, real;
        bool made;
    };

    // A failure of the driver turns the stage off for good: the game is shown as it was without it.
    bool broken, flow_supported, zero_supported;
    VkInstance instance;
    VkPhysicalDevice gpu;
    VkDevice device;
    VkQueue queue;
    uint32_t family;
    float tick;
    VkPhysicalDeviceMemoryProperties memory;
    VkPhysicalDeviceOpticalFlowPropertiesNV flow_limits;
    VkSampler sampler;
    VkDescriptorSetLayout draw_set, flow_set;
    VkPipelineLayout draw_layout, flow_layout;
    VkPipeline easu, rcas, gsr, luma, cut, resolve, interpolate;
    VkQueryPool queries;
    Flight flights[kFlights];
    unsigned flight;

    uint32_t width, height, out_width, out_height;
    Scaler scaler;
    Engine engine;
    bool history;
    unsigned newest, evict;
    uint64_t frames, number[2]; // of the game, and which ones `snapshot` holds
    unsigned revision; // changes when the sizes do, which leaves the outputs behind
    uint32_t luma_width, luma_height;
    VkOpticalFlowSessionNV sessions[2];
    zerofg::Interpolator *zero;
    StageImage imports[kImports], sharpened, snapshot[2], gray[2], vectors[2], cut_mask, motion, between;

    int64_t gpu_ns; // smoothed cost of a frame of the game
    int64_t lag_ns; // from handing a frame over to its first picture being ready

    PFN_vkGetAndroidHardwareBufferPropertiesANDROID buffer_properties;
    PFN_vkImportSemaphoreFdKHR import_fd;
    PFN_vkGetSemaphoreFdKHR get_fd;
    PFN_vkCmdPushDescriptorSetKHR push;
    PFN_vkCmdBeginRendering begin_rendering;
    PFN_vkCmdEndRendering end_rendering;
    PFN_vkCreateOpticalFlowSessionNV create_session;
    PFN_vkDestroyOpticalFlowSessionNV destroy_session;
    PFN_vkBindOpticalFlowSessionImageNV bind_session;
    PFN_vkCmdOpticalFlowExecuteNV execute_flow;

    bool open() {
        broken = !start();
        if (broken) STAGE_LOG("not available on this GPU");
        return !broken;
    }

    bool makes(Engine e) const { return !broken && (e == Engine::Adreno ? flow_supported : e == Engine::ZeroFg && zero_supported); }

    // Everything that depends on the sizes. Images keep their contents only while nothing changes.
    bool prepare(uint32_t w, uint32_t h, uint32_t ow, uint32_t oh, Scaler wanted, Engine maker) {
        if (w == width && h == height && ow == out_width && oh == out_height && wanted == scaler &&
            maker == engine) return !broken;
        if (broken) return false;
        drop();
        width = w;
        height = h;
        out_width = ow;
        out_height = oh;
        scaler = wanted;
        engine = maker;
        constexpr VkImageUsageFlags sampled = VK_IMAGE_USAGE_SAMPLED_BIT;
        if (scaler == Scaler::Fsr1 && !image(sharpened, ow, oh, kColour, sampled | VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT))
            return fail();
        if (engine == Engine::Adreno && !prepare_flow()) return fail();
        if (engine == Engine::ZeroFg && !prepare_zero()) {
            STAGE_LOG("zerofg: not available on this GPU");
            return zero_supported = false;
        }
        STAGE_LOG("%ux%u -> %ux%u scaler=%d frames=%s", w, h, ow, oh, (int)scaler,
                  engine == Engine::Adreno ? "adreno" : engine == Engine::ZeroFg ? "zerofg" : "no");
        return true;
    }

    void drop() {
        if (!width) return;
        vkDeviceWaitIdle(device);
        ++revision;
        for (Flight &f : flights) {
            f.busy = false;
            if (f.ready >= 0) close(f.ready);
            f.ready = -1;
        }
        for (VkOpticalFlowSessionNV &s : sessions) {
            if (s) destroy_session(device, s, nullptr);
            s = VK_NULL_HANDLE;
        }
        delete zero;
        zero = nullptr;
        forget_imports();
        for (StageImage *i : {&sharpened, &snapshot[0], &snapshot[1], &gray[0], &gray[1], &vectors[0], &vectors[1], &cut_mask,
                              &motion, &between})
            destroy(*i);
        width = height = out_width = out_height = 0;
        scaler = Scaler::Android;
        engine = Engine::None;
        history = false;
        gpu_ns = lag_ns = 0;
    }

    // The game gave its buffers back and will send others.
    void forget_imports() {
        bool any = false;
        for (StageImage &i : imports) any |= i.handle != VK_NULL_HANDLE;
        if (any) vkDeviceWaitIdle(device);
        for (StageImage &i : imports) destroy(i);
    }

    // Whether the last generated picture is still being made: the game would wait for ours.
    bool late() {
        Flight &last = flights[(flight + kFlights - 1) % kFlights];
        return last.busy && vkGetFenceStatus(device, last.fence) == VK_NOT_READY;
    }

    bool output(StageImage &dst) {
        AHardwareBuffer_Desc desc = {};
        desc.width = out_width;
        desc.height = out_height;
        desc.layers = 1;
        desc.format = AHARDWAREBUFFER_FORMAT_R8G8B8A8_UNORM;
        desc.usage = AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE | AHARDWAREBUFFER_USAGE_GPU_FRAMEBUFFER |
                     AHARDWAREBUFFER_USAGE_COMPOSER_OVERLAY;
        AHardwareBuffer *buffer = nullptr;
        if (AHardwareBuffer_allocate(&desc, &buffer)) return false;
        bool made = image(dst, out_width, out_height, kColour,
                          scaler == Scaler::Android ? VK_IMAGE_USAGE_TRANSFER_DST_BIT : VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT, buffer);
        AHardwareBuffer_release(buffer);
        if (!made) destroy(dst);
        return made;
    }

    void destroy(StageImage &i) {
        if (i.view) vkDestroyImageView(device, i.view, nullptr);
        if (i.handle) vkDestroyImage(device, i.handle, nullptr);
        if (i.memory) vkFreeMemory(device, i.memory, nullptr);
        if (i.buffer) AHardwareBuffer_release(i.buffer);
        i = {};
    }

    bool run(const Job &job, int64_t now, Done *done) {
        *done = {-1, -1, -1, false};
        measure();
        Flight &f = flights[flight % kFlights];
        if (f.busy) {
            VkResult r = vkWaitForFences(device, 1, &f.fence, VK_TRUE, kPatience);
            if (r == VK_TIMEOUT) return false;
            if (r != VK_SUCCESS) return fail();
            f.busy = false;
        }
        StageImage *game = import(job.game);
        if (!game) return fail();
        if (vkResetFences(device, 1, &f.fence) || vkResetCommandPool(device, f.pool, 0)) return fail();

        const bool making = job.keep && job.middle && history;
        VkSubmitInfo submits[3] = {};
        unsigned count = 0;
        VkCommandBuffer cmd = f.cmd[0];
        begin(cmd);
        const uint32_t query = 2 * (flight % kFlights);
        vkCmdResetQueryPool(cmd, queries, query, 2);
        vkCmdWriteTimestamp(cmd, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, queries, query);
        barrier(cmd, *game, kGeneral, kGeneral, 0, VK_ACCESS_MEMORY_READ_BIT, VK_QUEUE_FAMILY_FOREIGN_EXT, family);
        StageImage *source = game;
        if (job.keep) {
            newest ^= 1;
            number[newest] = ++frames;
            source = &snapshot[newest];
            barrier(cmd, *source, VK_IMAGE_LAYOUT_UNDEFINED, kGeneral, VK_ACCESS_MEMORY_READ_BIT, VK_ACCESS_TRANSFER_WRITE_BIT);
            copy(cmd, *game, *source, width, height);
            barrier(cmd, *source, kGeneral, kGeneral, VK_ACCESS_TRANSFER_WRITE_BIT, VK_ACCESS_MEMORY_READ_BIT);
            barrier(cmd, *game, kGeneral, kGeneral, 0, 0, family, VK_QUEUE_FAMILY_FOREIGN_EXT);
            STAGE_TRY(vkEndCommandBuffer(cmd));
            submits[count++] = submission(f, 0);

            cmd = f.cmd[1];
            begin(cmd);
            const bool made = engine == Engine::ZeroFg ? making && ask_zero(cmd) : follow(cmd, making);
            if (making) show(cmd, made ? between : *source, *job.middle, job.sharpness);
            STAGE_TRY(vkEndCommandBuffer(cmd));
            submits[count++] = submission(f, 1);
            if (!making) submits[1].signalSemaphoreCount = 0;

            cmd = f.cmd[2];
            begin(cmd);
        }
        show(cmd, *source, *job.real, job.sharpness);
        if (!job.keep) barrier(cmd, *game, kGeneral, kGeneral, 0, 0, family, VK_QUEUE_FAMILY_FOREIGN_EXT);
        vkCmdWriteTimestamp(cmd, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT, queries, query + 1);
        STAGE_TRY(vkEndCommandBuffer(cmd));
        submits[count++] = submission(f, job.keep ? 2 : 0);

        // The first submission waits for the game, and each picture for the display to let go of its buffer.
        VkSemaphore first[2];
        uint32_t waits = 0;
        if (!wait_for(job.ready, f.wait[0], first, &waits)) return fail();
        if (!job.keep && !wait_for(job.real_free, f.wait[2], first, &waits)) return fail();
        submits[0].waitSemaphoreCount = waits;
        submits[0].pWaitSemaphores = first;
        VkSemaphore second, third;
        if (job.keep) {
            if (making && !wait_for(job.middle_free, f.wait[1], &second, &submits[1].waitSemaphoreCount)) return fail();
            if (!wait_for(job.real_free, f.wait[2], &third, &submits[2].waitSemaphoreCount)) return fail();
            submits[1].pWaitSemaphores = &second;
            submits[2].pWaitSemaphores = &third;
        }
        if (vkQueueSubmit(queue, count, submits, f.fence)) return fail();
        f.busy = true;
        ++flight;
        if (!export_fd(f.signal[0], &done->consumed) || (making && !export_fd(f.signal[1], &done->middle)) ||
            (job.keep && !export_fd(f.signal[2], &done->real))) return fail();
        if (!job.keep && done->consumed >= 0) done->real = fcntl(done->consumed, F_DUPFD_CLOEXEC, 0);
        int first_picture = making ? done->middle : done->real;
        if (f.ready >= 0) close(f.ready);
        // Waiting for the display to give a buffer back is not work, and counting it would make the wait longer.
        for (int free : {making ? job.middle_free : -1, making ? -1 : job.real_free})
            if (free >= 0 && !signalled(free)) first_picture = -1;
        f.ready = first_picture >= 0 ? fcntl(first_picture, F_DUPFD_CLOEXEC, 0) : -1;
        f.at = now;
        history = job.keep;
        done->made = making;
        return true;
    }

private:
    bool fail() {
        broken = true;
        STAGE_LOG("stopped after an error");
        return false;
    }

    bool start() {
        VkApplicationInfo app = {VK_STRUCTURE_TYPE_APPLICATION_INFO};
        app.apiVersion = VK_API_VERSION_1_3;
        VkInstanceCreateInfo ci = {VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO};
        ci.pApplicationInfo = &app;
        STAGE_TRY(vkCreateInstance(&ci, nullptr, &instance));
        uint32_t count = 1;
        VkResult found = vkEnumeratePhysicalDevices(instance, &count, &gpu);
        if ((found != VK_SUCCESS && found != VK_INCOMPLETE) || !count) return false;
        VkPhysicalDeviceProperties props;
        vkGetPhysicalDeviceProperties(gpu, &props);
        if (props.apiVersion < VK_API_VERSION_1_3) return false;
        tick = props.limits.timestampPeriod;
        vkGetPhysicalDeviceMemoryProperties(gpu, &memory);

        VkQueueFamilyProperties families[16];
        count = 16;
        vkGetPhysicalDeviceQueueFamilyProperties(gpu, &count, families);
        constexpr VkQueueFlags needed = VK_QUEUE_GRAPHICS_BIT | VK_QUEUE_COMPUTE_BIT;
        for (family = 0; family < count && (families[family].queueFlags & needed) != needed;) ++family;
        if (family == count) return false;
        VkPhysicalDeviceFeatures has;
        vkGetPhysicalDeviceFeatures(gpu, &has);
        flow_supported = has.shaderStorageImageExtendedFormats && find_flow(families[family].queueFlags);
        zero_supported = has.shaderStorageImageExtendedFormats;

        const char *extensions[] = {"VK_EXT_queue_family_foreign", "VK_ANDROID_external_memory_android_hardware_buffer",
                                    "VK_KHR_external_semaphore_fd", "VK_KHR_push_descriptor", "VK_KHR_global_priority",
                                    "VK_NV_optical_flow"};
        VkPhysicalDeviceOpticalFlowFeaturesNV flow = {VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_OPTICAL_FLOW_FEATURES_NV, nullptr, VK_TRUE};
        VkPhysicalDeviceVulkan13Features core = {VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_3_FEATURES};
        core.pNext = flow_supported ? &flow : nullptr;
        core.dynamicRendering = core.synchronization2 = VK_TRUE;
        VkPhysicalDeviceFeatures features = {};
        features.shaderStorageImageExtendedFormats = has.shaderStorageImageExtendedFormats;
        const float priority = 1;
        // Ahead of the game, whose next frame can wait for this one to be shown.
        VkDeviceQueueGlobalPriorityCreateInfoKHR ahead = {VK_STRUCTURE_TYPE_DEVICE_QUEUE_GLOBAL_PRIORITY_CREATE_INFO_KHR, nullptr,
                                                          VK_QUEUE_GLOBAL_PRIORITY_HIGH_KHR};
        VkDeviceQueueCreateInfo qi = {VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO, &ahead, 0, family, 1, &priority};
        VkDeviceCreateInfo dc = {VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO, &core, 0, 1, &qi, 0, nullptr,
                                 flow_supported ? 6u : 5u, extensions, &features};
        VkResult made = vkCreateDevice(gpu, &dc, nullptr, &device);
        if (made == VK_ERROR_NOT_PERMITTED_KHR || made == VK_ERROR_INITIALIZATION_FAILED) {
            qi.pNext = nullptr;
            made = vkCreateDevice(gpu, &dc, nullptr, &device);
        }
        STAGE_TRY(made);
        vkGetDeviceQueue(device, family, 0, &queue);
#define STAGE_LOAD(field, name) field = (decltype(field))vkGetDeviceProcAddr(device, name)
        STAGE_LOAD(buffer_properties, "vkGetAndroidHardwareBufferPropertiesANDROID");
        STAGE_LOAD(import_fd, "vkImportSemaphoreFdKHR");
        STAGE_LOAD(get_fd, "vkGetSemaphoreFdKHR");
        STAGE_LOAD(push, "vkCmdPushDescriptorSetKHR");
        STAGE_LOAD(begin_rendering, "vkCmdBeginRendering");
        STAGE_LOAD(end_rendering, "vkCmdEndRendering");
        STAGE_LOAD(create_session, "vkCreateOpticalFlowSessionNV");
        STAGE_LOAD(destroy_session, "vkDestroyOpticalFlowSessionNV");
        STAGE_LOAD(bind_session, "vkBindOpticalFlowSessionImageNV");
        STAGE_LOAD(execute_flow, "vkCmdOpticalFlowExecuteNV");
#undef STAGE_LOAD
        if (!buffer_properties || !import_fd || !get_fd || !push || !begin_rendering || !end_rendering) return false;
        flow_supported = flow_supported && create_session && destroy_session && bind_session && execute_flow;
        STAGE_LOG("priority=%s adreno=%d zerofg=%d", qi.pNext ? "high" : "normal", flow_supported, zero_supported);
        return objects() && pipelines();
    }

    bool find_flow(VkQueueFlags queues) {
        if (!(queues & VK_QUEUE_OPTICAL_FLOW_BIT_NV)) return false;
        VkPhysicalDeviceOpticalFlowFeaturesNV flow = {VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_OPTICAL_FLOW_FEATURES_NV};
        VkPhysicalDeviceFeatures2 features = {VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FEATURES_2, &flow, {}};
        vkGetPhysicalDeviceFeatures2(gpu, &features);
        flow_limits = {VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_OPTICAL_FLOW_PROPERTIES_NV};
        VkPhysicalDeviceProperties2 props = {VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_PROPERTIES_2, &flow_limits, {}};
        vkGetPhysicalDeviceProperties2(gpu, &props);
        // The vectors of another maker's engine have not been checked against these shaders.
        if (props.properties.vendorID != 0x5143 || !flow.opticalFlow ||
            !(flow_limits.supportedOutputGridSizes & VK_OPTICAL_FLOW_GRID_SIZE_8X8_BIT_NV)) return false;
        auto formats = (PFN_vkGetPhysicalDeviceOpticalFlowImageFormatsNV)vkGetInstanceProcAddr(
            instance, "vkGetPhysicalDeviceOpticalFlowImageFormatsNV");
        if (!formats) return false;
        for (VkOpticalFlowUsageFlagsNV usage : {VK_OPTICAL_FLOW_USAGE_INPUT_BIT_NV, VK_OPTICAL_FLOW_USAGE_OUTPUT_BIT_NV}) {
            VkOpticalFlowImageFormatInfoNV query = {VK_STRUCTURE_TYPE_OPTICAL_FLOW_IMAGE_FORMAT_INFO_NV, nullptr, usage};
            VkOpticalFlowImageFormatPropertiesNV types[32] = {};
            for (auto &t : types) t.sType = VK_STRUCTURE_TYPE_OPTICAL_FLOW_IMAGE_FORMAT_PROPERTIES_NV;
            uint32_t count = 32;
            if (formats(gpu, &query, &count, types) != VK_SUCCESS) return false;
            const VkFormat wanted = usage == VK_OPTICAL_FLOW_USAGE_INPUT_BIT_NV ? VK_FORMAT_R8_UNORM : kVectors;
            bool has = false;
            for (uint32_t i = 0; i < count; ++i) has |= types[i].format == wanted;
            if (!has) return false;
        }
        return true;
    }

    static VkDescriptorType binding(uint32_t i) {
        return i == 1 || i == 4 || i == 8 || i == 10 ? VK_DESCRIPTOR_TYPE_STORAGE_IMAGE
                                                     : VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER;
    }

    bool objects() {
        VkSamplerCreateInfo sc = {VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO};
        sc.magFilter = sc.minFilter = VK_FILTER_LINEAR;
        sc.addressModeU = sc.addressModeV = sc.addressModeW = VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE;
        STAGE_TRY(vkCreateSampler(device, &sc, nullptr, &sampler));

        VkDescriptorSetLayoutBinding slots[kBindings] = {};
        VkDescriptorSetLayoutCreateInfo sl = {VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO, nullptr,
                                              VK_DESCRIPTOR_SET_LAYOUT_CREATE_PUSH_DESCRIPTOR_BIT_KHR, 1, slots};
        slots[0] = {0, VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, 1, VK_SHADER_STAGE_FRAGMENT_BIT, nullptr};
        STAGE_TRY(vkCreateDescriptorSetLayout(device, &sl, nullptr, &draw_set));
        for (uint32_t i = 0; i < kBindings; ++i) slots[i] = {i, binding(i), 1, VK_SHADER_STAGE_COMPUTE_BIT, nullptr};
        sl.bindingCount = kBindings;
        STAGE_TRY(vkCreateDescriptorSetLayout(device, &sl, nullptr, &flow_set));

        VkPushConstantRange constants = {VK_SHADER_STAGE_VERTEX_BIT | VK_SHADER_STAGE_FRAGMENT_BIT, 0, sizeof(Constants)};
        VkPipelineLayoutCreateInfo pl = {VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO, nullptr, 0, 1, &draw_set, 1, &constants};
        STAGE_TRY(vkCreatePipelineLayout(device, &pl, nullptr, &draw_layout));
        pl.pSetLayouts = &flow_set;
        pl.pushConstantRangeCount = 0;
        STAGE_TRY(vkCreatePipelineLayout(device, &pl, nullptr, &flow_layout));

        VkQueryPoolCreateInfo qp = {VK_STRUCTURE_TYPE_QUERY_POOL_CREATE_INFO};
        qp.queryType = VK_QUERY_TYPE_TIMESTAMP;
        qp.queryCount = 2 * kFlights;
        STAGE_TRY(vkCreateQueryPool(device, &qp, nullptr, &queries));

        VkExportSemaphoreCreateInfo exported = {VK_STRUCTURE_TYPE_EXPORT_SEMAPHORE_CREATE_INFO, nullptr,
                                                VK_EXTERNAL_SEMAPHORE_HANDLE_TYPE_SYNC_FD_BIT};
        VkSemaphoreCreateInfo sem = {VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO};
        VkSemaphoreCreateInfo out = {VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO, &exported, 0};
        VkFenceCreateInfo fence = {VK_STRUCTURE_TYPE_FENCE_CREATE_INFO};
        VkCommandPoolCreateInfo pc = {VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO, nullptr, VK_COMMAND_POOL_CREATE_TRANSIENT_BIT, family};
        for (Flight &f : flights) {
            f.ready = -1;
            STAGE_TRY(vkCreateCommandPool(device, &pc, nullptr, &f.pool));
            VkCommandBufferAllocateInfo ca = {VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO, nullptr, f.pool,
                                              VK_COMMAND_BUFFER_LEVEL_PRIMARY, 3};
            STAGE_TRY(vkAllocateCommandBuffers(device, &ca, f.cmd));
            STAGE_TRY(vkCreateFence(device, &fence, nullptr, &f.fence));
            for (VkSemaphore &s : f.wait) STAGE_TRY(vkCreateSemaphore(device, &sem, nullptr, &s));
            for (VkSemaphore &s : f.signal) STAGE_TRY(vkCreateSemaphore(device, &out, nullptr, &s));
        }
        return true;
    }

    // The largest of the blocks the fragment shaders take. All start with the rectangle.
    struct Constants {
        float ndc[4];
        union {
            struct {
                float con[4][4];
                float size[2];
            } easu;
            struct {
                float con[4];
                float size[2];
            } rcas;
            struct {
                float viewport[4];
                float sharpness;
            } gsr;
        };
    };

    bool module(const uint32_t *code, size_t size, VkShaderModule *out) {
        VkShaderModuleCreateInfo ci = {VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO, nullptr, 0, size, code};
        STAGE_TRY(vkCreateShaderModule(device, &ci, nullptr, out));
        return true;
    }

    template<size_t N>
    bool compute(const uint32_t (&code)[N], VkPipeline *out) {
        VkShaderModule shader;
        if (!module(code, sizeof(code), &shader)) return false;
        VkComputePipelineCreateInfo ci = {VK_STRUCTURE_TYPE_COMPUTE_PIPELINE_CREATE_INFO};
        ci.layout = flow_layout;
        ci.stage = {VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO, nullptr, 0, VK_SHADER_STAGE_COMPUTE_BIT, shader, "main", nullptr};
        VkResult made = vkCreateComputePipelines(device, VK_NULL_HANDLE, 1, &ci, nullptr, out);
        vkDestroyShaderModule(device, shader, nullptr);
        STAGE_TRY(made);
        return true;
    }

    template<size_t N>
    bool drawing(VkShaderModule vertex, const uint32_t (&code)[N], VkPipeline *out) {
        VkShaderModule fragment;
        if (!module(code, sizeof(code), &fragment)) return false;
        VkPipelineShaderStageCreateInfo stages[2] = {
            {VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO, nullptr, 0, VK_SHADER_STAGE_VERTEX_BIT, vertex, "main", nullptr},
            {VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO, nullptr, 0, VK_SHADER_STAGE_FRAGMENT_BIT, fragment, "main", nullptr},
        };
        VkPipelineVertexInputStateCreateInfo input = {VK_STRUCTURE_TYPE_PIPELINE_VERTEX_INPUT_STATE_CREATE_INFO};
        VkPipelineInputAssemblyStateCreateInfo assembly = {VK_STRUCTURE_TYPE_PIPELINE_INPUT_ASSEMBLY_STATE_CREATE_INFO};
        assembly.topology = VK_PRIMITIVE_TOPOLOGY_TRIANGLE_STRIP;
        VkPipelineViewportStateCreateInfo viewport = {VK_STRUCTURE_TYPE_PIPELINE_VIEWPORT_STATE_CREATE_INFO};
        viewport.viewportCount = viewport.scissorCount = 1;
        VkPipelineRasterizationStateCreateInfo raster = {VK_STRUCTURE_TYPE_PIPELINE_RASTERIZATION_STATE_CREATE_INFO};
        raster.lineWidth = 1;
        VkPipelineMultisampleStateCreateInfo samples = {VK_STRUCTURE_TYPE_PIPELINE_MULTISAMPLE_STATE_CREATE_INFO};
        samples.rasterizationSamples = VK_SAMPLE_COUNT_1_BIT;
        VkPipelineColorBlendAttachmentState target = {};
        target.colorWriteMask = 15;
        VkPipelineColorBlendStateCreateInfo blend = {VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO};
        blend.attachmentCount = 1;
        blend.pAttachments = &target;
        const VkDynamicState states[] = {VK_DYNAMIC_STATE_VIEWPORT, VK_DYNAMIC_STATE_SCISSOR};
        VkPipelineDynamicStateCreateInfo dynamic = {VK_STRUCTURE_TYPE_PIPELINE_DYNAMIC_STATE_CREATE_INFO, nullptr, 0, 2, states};
        VkPipelineRenderingCreateInfo rendering = {VK_STRUCTURE_TYPE_PIPELINE_RENDERING_CREATE_INFO};
        rendering.colorAttachmentCount = 1;
        rendering.pColorAttachmentFormats = &kColour;
        VkGraphicsPipelineCreateInfo ci = {VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO};
        ci.pNext = &rendering;
        ci.stageCount = 2;
        ci.pStages = stages;
        ci.pVertexInputState = &input;
        ci.pInputAssemblyState = &assembly;
        ci.pViewportState = &viewport;
        ci.pRasterizationState = &raster;
        ci.pMultisampleState = &samples;
        ci.pColorBlendState = &blend;
        ci.pDynamicState = &dynamic;
        ci.layout = draw_layout;
        VkResult made = vkCreateGraphicsPipelines(device, VK_NULL_HANDLE, 1, &ci, nullptr, out);
        vkDestroyShaderModule(device, fragment, nullptr);
        STAGE_TRY(made);
        return true;
    }

    bool pipelines() {
        VkShaderModule vertex;
        if (!module(spirv::quad, sizeof(spirv::quad), &vertex)) return false;
        bool made = drawing(vertex, spirv::easu, &easu) && drawing(vertex, spirv::rcas, &rcas) && drawing(vertex, spirv::gsr, &gsr);
        vkDestroyShaderModule(device, vertex, nullptr);
        return made && (!flow_supported || (compute(spirv::luma, &luma) && compute(spirv::cut, &cut) &&
                                            compute(spirv::resolve, &resolve) && compute(spirv::interpolate, &interpolate)));
    }

    bool prepare_flow() {
        luma_width = (width + 15) / 16 * 8;
        luma_height = (height + 15) / 16 * 8;
        if (luma_width < flow_limits.minWidth) luma_width = flow_limits.minWidth;
        if (luma_height < flow_limits.minHeight) luma_height = flow_limits.minHeight;
        if (!flow_supported || luma_width > flow_limits.maxWidth || luma_height > flow_limits.maxHeight ||
            luma_width % 8 || luma_height % 8) return false;
        constexpr VkImageUsageFlags sampled = VK_IMAGE_USAGE_SAMPLED_BIT, storage = VK_IMAGE_USAGE_STORAGE_BIT,
                                    from = VK_IMAGE_USAGE_TRANSFER_SRC_BIT, to = VK_IMAGE_USAGE_TRANSFER_DST_BIT;
        for (StageImage &i : snapshot)
            if (!image(i, width, height, kColour, sampled | from | to)) return false;
        for (StageImage &i : gray)
            if (!image(i, luma_width, luma_height, VK_FORMAT_R8_UNORM, sampled | storage | from | to)) return false;
        for (StageImage &i : vectors)
            if (!image(i, luma_width / 8, luma_height / 8, kVectors, sampled | storage)) return false;
        if (!image(cut_mask, 32, 16, VK_FORMAT_R8_UNORM, sampled | storage) ||
            !image(motion, luma_width / 2, luma_height / 2, kVectors, sampled | storage) ||
            !image(between, width, height, kColour, sampled | storage | from)) return false;
        VkOpticalFlowSessionCreateInfoNV ci = {VK_STRUCTURE_TYPE_OPTICAL_FLOW_SESSION_CREATE_INFO_NV};
        ci.width = luma_width;
        ci.height = luma_height;
        ci.imageFormat = VK_FORMAT_R8_UNORM;
        ci.flowVectorFormat = kVectors;
        ci.outputGridSize = VK_OPTICAL_FLOW_GRID_SIZE_8X8_BIT_NV;
        ci.performanceLevel = VK_OPTICAL_FLOW_PERFORMANCE_LEVEL_FAST_NV;
        // This driver reports displacement from REFERENCE to INPUT.
        for (unsigned i = 0; i < 2; ++i) {
            STAGE_TRY(create_session(device, &ci, nullptr, &sessions[i]));
            STAGE_TRY(bind_session(device, sessions[i], VK_OPTICAL_FLOW_SESSION_BINDING_POINT_INPUT_NV, gray[1 - i].view, kGeneral));
            STAGE_TRY(bind_session(device, sessions[i], VK_OPTICAL_FLOW_SESSION_BINDING_POINT_REFERENCE_NV, gray[i].view, kGeneral));
            STAGE_TRY(bind_session(device, sessions[i], VK_OPTICAL_FLOW_SESSION_BINDING_POINT_FLOW_VECTOR_NV, vectors[i].view, kGeneral));
        }
        return true;
    }

    bool prepare_zero() {
        constexpr VkImageUsageFlags sampled = VK_IMAGE_USAGE_SAMPLED_BIT, from = VK_IMAGE_USAGE_TRANSFER_SRC_BIT;
        for (StageImage &i : snapshot)
            if (!image(i, width, height, kColour, sampled | from | VK_IMAGE_USAGE_TRANSFER_DST_BIT)) return false;
        if (!image(between, width, height, kZeroFg, sampled | from | VK_IMAGE_USAGE_STORAGE_BIT)) return false;
        VkPhysicalDeviceVulkan13Properties sizes = {VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_3_PROPERTIES};
        VkPhysicalDeviceSubgroupProperties groups = {VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_SUBGROUP_PROPERTIES, &sizes};
        VkPhysicalDeviceProperties2 props = {VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_PROPERTIES_2, &groups, {}};
        vkGetPhysicalDeviceProperties2(gpu, &props);
        zerofg::CreateInfo ci;
        ci.vulkan = {instance, gpu, device, vkGetInstanceProcAddr, nullptr};
        ci.mode = zerofg::Mode::kReallyZero;
        ci.frame_context_count = kFlights;
        ci.capabilities.effective_api_version = VK_API_VERSION_1_3;
        ci.capabilities.synchronization2_enabled = ci.capabilities.shader_storage_image_extended_formats_enabled = true;
        ci.capabilities.subgroup_size = groups.subgroupSize;
        ci.capabilities.subgroup_supported_stages = groups.supportedStages;
        ci.capabilities.subgroup_supported_operations = groups.supportedOperations;
        ci.capabilities.subgroup_min_size = sizes.minSubgroupSize;
        ci.capabilities.subgroup_max_size = sizes.maxSubgroupSize;
        // Its fast paths first, then the form that any Vulkan 1.3 GPU takes.
        for (zerofg::Backend backend : {zerofg::Backend::kAuto, zerofg::Backend::kCompat}) {
            ci.backend = backend;
            zerofg::Status status = zerofg::Status::kSuccess;
            zero = zerofg::Interpolator::Create(ci, &status).release();
            if (zero) status = zero->Resize(width, height, kColour, kZeroFg);
            if (zero && status == zerofg::Status::kSuccess) return true;
            STAGE_LOG("zerofg: backend %d gave %d", (int)backend, (int)status);
            delete zero;
            zero = nullptr;
        }
        return false;
    }

    zerofg::Image lend(const StageImage &i, VkFormat format, VkImageUsageFlags usage, uint64_t sequence) const {
        zerofg::Image out;
        out.image = i.handle;
        out.view = i.view;
        out.layout = kGeneral;
        out.format = format;
        out.width = width;
        out.height = height;
        out.usage = usage;
        out.sequence = sequence;
        return out;
    }

    bool ask_zero(VkCommandBuffer cmd) {
        constexpr VkAccessFlags read = VK_ACCESS_MEMORY_READ_BIT, write = VK_ACCESS_MEMORY_WRITE_BIT;
        barrier(cmd, between, VK_IMAGE_LAYOUT_UNDEFINED, kGeneral, read, write);
        constexpr VkImageUsageFlags given = VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT;
        zerofg::Status status = zero->Interpolate(
            cmd, flight % kFlights, lend(snapshot[newest ^ 1], kColour, given | VK_IMAGE_USAGE_TRANSFER_DST_BIT, number[newest ^ 1]),
            lend(snapshot[newest], kColour, given | VK_IMAGE_USAGE_TRANSFER_DST_BIT, number[newest]), .5f,
            lend(between, kZeroFg, given | VK_IMAGE_USAGE_STORAGE_BIT, 0));
        barrier(cmd, between, kGeneral, kGeneral, write, read);
        if (status == zerofg::Status::kSuccess) return true;
        STAGE_LOG("zerofg: stopped with %d", (int)status);
        return zero_supported = false;
    }

    bool image(StageImage &dst, uint32_t w, uint32_t h, VkFormat format, VkImageUsageFlags usage, AHardwareBuffer *buffer = nullptr) {
        VkExternalMemoryImageCreateInfo external = {VK_STRUCTURE_TYPE_EXTERNAL_MEMORY_IMAGE_CREATE_INFO, nullptr,
                                                    VK_EXTERNAL_MEMORY_HANDLE_TYPE_ANDROID_HARDWARE_BUFFER_BIT_ANDROID};
        VkImageCreateInfo ci = {VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO};
        ci.pNext = buffer ? &external : nullptr;
        ci.imageType = VK_IMAGE_TYPE_2D;
        ci.format = format;
        ci.extent = {w, h, 1};
        ci.mipLevels = ci.arrayLayers = 1;
        ci.samples = VK_SAMPLE_COUNT_1_BIT;
        ci.usage = usage;
        STAGE_TRY(vkCreateImage(device, &ci, nullptr, &dst.handle));
        VkImportAndroidHardwareBufferInfoANDROID handed = {VK_STRUCTURE_TYPE_IMPORT_ANDROID_HARDWARE_BUFFER_INFO_ANDROID, nullptr, buffer};
        VkMemoryDedicatedAllocateInfo dedicated = {VK_STRUCTURE_TYPE_MEMORY_DEDICATED_ALLOCATE_INFO, &handed, dst.handle, VK_NULL_HANDLE};
        VkMemoryAllocateInfo alloc = {VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO};
        uint32_t types;
        if (buffer) {
            VkAndroidHardwareBufferPropertiesANDROID props = {VK_STRUCTURE_TYPE_ANDROID_HARDWARE_BUFFER_PROPERTIES_ANDROID};
            STAGE_TRY(buffer_properties(device, buffer, &props));
            alloc.pNext = &dedicated;
            alloc.allocationSize = props.allocationSize;
            types = props.memoryTypeBits;
        } else {
            VkMemoryRequirements needs;
            vkGetImageMemoryRequirements(device, dst.handle, &needs);
            alloc.allocationSize = needs.size;
            types = needs.memoryTypeBits;
        }
        if (!types) return false;
        alloc.memoryTypeIndex = (uint32_t)__builtin_ctz(types);
        for (uint32_t i = 0; i < memory.memoryTypeCount; ++i)
            if ((types & (1u << i)) && (memory.memoryTypes[i].propertyFlags & VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT)) {
                alloc.memoryTypeIndex = i;
                break;
            }
        STAGE_TRY(vkAllocateMemory(device, &alloc, nullptr, &dst.memory));
        STAGE_TRY(vkBindImageMemory(device, dst.handle, dst.memory, 0));
        if (usage & ~(VkImageUsageFlags)(VK_IMAGE_USAGE_TRANSFER_SRC_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT)) {
            VkImageViewCreateInfo vi = {VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO};
            vi.image = dst.handle;
            vi.viewType = VK_IMAGE_VIEW_TYPE_2D;
            vi.format = format;
            vi.subresourceRange = kWhole;
            STAGE_TRY(vkCreateImageView(device, &vi, nullptr, &dst.view));
        }
        if (buffer) AHardwareBuffer_acquire(buffer);
        dst.buffer = buffer;
        return true;
    }

    StageImage *import(AHardwareBuffer *buffer) {
        for (StageImage &i : imports)
            if (i.buffer == buffer) return &i;
        StageImage &slot = imports[evict++ % kImports];
        if (slot.handle) vkDeviceWaitIdle(device);
        destroy(slot);
        if (image(slot, width, height, kColour, VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT, buffer)) return &slot;
        destroy(slot);
        return nullptr;
    }

    void begin(VkCommandBuffer cmd) {
        VkCommandBufferBeginInfo bi = {VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO};
        bi.flags = VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT;
        vkBeginCommandBuffer(cmd, &bi);
    }

    static void barrier(VkCommandBuffer cmd, StageImage &i, VkImageLayout before, VkImageLayout after, VkAccessFlags src, VkAccessFlags dst,
                        uint32_t from = VK_QUEUE_FAMILY_IGNORED, uint32_t to = VK_QUEUE_FAMILY_IGNORED) {
        VkImageMemoryBarrier b = {VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER, nullptr, src, dst, before, after, from, to, i.handle, kWhole};
        vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, 0, 0, nullptr, 0, nullptr, 1, &b);
    }

    static void copy(VkCommandBuffer cmd, StageImage &src, StageImage &dst, uint32_t w, uint32_t h) {
        VkImageCopy area = {};
        area.srcSubresource = area.dstSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1};
        area.extent = {w, h, 1};
        vkCmdCopyImage(cmd, src.handle, kGeneral, dst.handle, kGeneral, 1, &area);
    }

    // A copy between formats.
    static void convert(VkCommandBuffer cmd, StageImage &src, StageImage &dst, uint32_t w, uint32_t h) {
        VkImageBlit area = {};
        area.srcSubresource = area.dstSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1};
        area.srcOffsets[1] = area.dstOffsets[1] = {(int32_t)w, (int32_t)h, 1};
        vkCmdBlitImage(cmd, src.handle, kGeneral, dst.handle, kGeneral, 1, &area, VK_FILTER_NEAREST);
    }

    void draw(VkCommandBuffer cmd, VkPipeline pipeline, StageImage &src, VkImageLayout layout, StageImage &dst, const Constants &constants) {
        barrier(cmd, dst, VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL, 0, VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT);
        VkRenderingAttachmentInfo target = {VK_STRUCTURE_TYPE_RENDERING_ATTACHMENT_INFO};
        target.imageView = dst.view;
        target.imageLayout = VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL;
        target.loadOp = VK_ATTACHMENT_LOAD_OP_DONT_CARE;
        target.storeOp = VK_ATTACHMENT_STORE_OP_STORE;
        VkRenderingInfo rendering = {VK_STRUCTURE_TYPE_RENDERING_INFO};
        rendering.renderArea.extent = {out_width, out_height};
        rendering.layerCount = rendering.colorAttachmentCount = 1;
        rendering.pColorAttachments = &target;
        begin_rendering(cmd, &rendering);
        VkViewport viewport = {0, 0, (float)out_width, (float)out_height, 0, 1};
        vkCmdSetViewport(cmd, 0, 1, &viewport);
        vkCmdSetScissor(cmd, 0, 1, &rendering.renderArea);
        vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, pipeline);
        VkDescriptorImageInfo info = {sampler, src.view, layout};
        VkWriteDescriptorSet write = {VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET};
        write.descriptorCount = 1;
        write.descriptorType = VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER;
        write.pImageInfo = &info;
        push(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, draw_layout, 0, 1, &write);
        vkCmdPushConstants(cmd, draw_layout, VK_SHADER_STAGE_VERTEX_BIT | VK_SHADER_STAGE_FRAGMENT_BIT, 0, sizeof(constants), &constants);
        vkCmdDraw(cmd, 4, 1, 0, 0);
        end_rendering(cmd);
    }

    // `src` in GENERAL and readable. Leaves `dst` for the display.
    void show(VkCommandBuffer cmd, StageImage &src, StageImage &dst, float sharpness) {
        if (scaler == Scaler::Android) {
            barrier(cmd, dst, VK_IMAGE_LAYOUT_UNDEFINED, kGeneral, 0, VK_ACCESS_TRANSFER_WRITE_BIT);
            if (engine == Engine::ZeroFg && &src == &between) convert(cmd, src, dst, width, height);
            else copy(cmd, src, dst, width, height);
            barrier(cmd, dst, kGeneral, kGeneral, VK_ACCESS_TRANSFER_WRITE_BIT, 0, family, VK_QUEUE_FAMILY_FOREIGN_EXT);
            return;
        }
        const float iw = (float)width, ih = (float)height, ow = (float)out_width, oh = (float)out_height;
        Constants c = {{-1, -1, 1, 1}, {}};
        if (scaler == Scaler::Gsr) {
            c.gsr = {{1 / iw, 1 / ih, iw, ih}, .5f + 4 * sharpness};
            draw(cmd, gsr, src, kGeneral, dst, c);
        } else {
            c.easu = {{{iw / ow, ih / oh, .5f * iw / ow - .5f, .5f * ih / oh - .5f},
                       {1 / iw, 1 / ih, 1 / iw, -1 / ih},
                       {-1 / iw, 2 / ih, 1 / iw, 2 / ih},
                       {0, 4 / ih, 0, 0}},
                      {ow, oh}};
            StageImage &scaled = sharpness > 0 ? sharpened : dst;
            draw(cmd, easu, src, kGeneral, scaled, c);
            if (sharpness > 0) {
                barrier(cmd, sharpened, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL,
                        VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT, VK_ACCESS_SHADER_READ_BIT);
                c.rcas = {{sharpness, 0, 0, 0}, {ow, oh}};
                draw(cmd, rcas, sharpened, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL, dst, c);
            }
        }
        barrier(cmd, dst, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL, kGeneral, VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT, 0, family,
                VK_QUEUE_FAMILY_FOREIGN_EXT);
    }

    static void dispatch(VkCommandBuffer cmd, VkPipeline pipeline, uint32_t w, uint32_t h) {
        vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, pipeline);
        vkCmdDispatch(cmd, (w + 15) / 16, (h + 7) / 8, 1);
    }

    // Keeps up with the newest frame, and makes the picture halfway to it from the one before.
    bool follow(VkCommandBuffer cmd, bool make) {
        constexpr VkAccessFlags read = VK_ACCESS_MEMORY_READ_BIT, write = VK_ACCESS_MEMORY_WRITE_BIT;
        constexpr VkImageLayout nothing = VK_IMAGE_LAYOUT_UNDEFINED;
        if (make) {
            barrier(cmd, gray[0], nothing, kGeneral, read, write);
            copy(cmd, gray[1], gray[0], luma_width, luma_height);
            barrier(cmd, gray[0], kGeneral, kGeneral, write, read);
        }
        StageImage *bound[kBindings] = {&snapshot[newest], &gray[1], &gray[0], &vectors[0], &between, &gray[1],
                                        &snapshot[newest ^ 1], &vectors[1], &cut_mask, &cut_mask, &motion, &motion};
        VkDescriptorImageInfo info[kBindings];
        VkWriteDescriptorSet writes[kBindings] = {};
        for (uint32_t i = 0; i < kBindings; ++i) {
            info[i] = {sampler, bound[i]->view, kGeneral};
            writes[i].sType = VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET;
            writes[i].dstBinding = i;
            writes[i].descriptorCount = 1;
            writes[i].descriptorType = binding(i);
            writes[i].pImageInfo = &info[i];
        }
        push(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, flow_layout, 0, kBindings, writes);
        barrier(cmd, gray[1], nothing, kGeneral, read, write);
        dispatch(cmd, luma, luma_width, luma_height);
        barrier(cmd, gray[1], kGeneral, kGeneral, write, read);
        if (!make) return false;
        for (unsigned i = 0; i < 2; ++i) {
            VkOpticalFlowExecuteInfoNV ex = {VK_STRUCTURE_TYPE_OPTICAL_FLOW_EXECUTE_INFO_NV};
            ex.flags = VK_OPTICAL_FLOW_EXECUTE_DISABLE_TEMPORAL_HINTS_BIT_NV;
            barrier(cmd, vectors[i], nothing, kGeneral, read, write);
            execute_flow(cmd, sessions[i], &ex);
            barrier(cmd, vectors[i], kGeneral, kGeneral, write, read);
        }
        barrier(cmd, motion, nothing, kGeneral, read, write);
        dispatch(cmd, resolve, luma_width / 2, luma_height / 2);
        barrier(cmd, motion, kGeneral, kGeneral, write, read);
        barrier(cmd, cut_mask, nothing, kGeneral, read, write);
        dispatch(cmd, cut, 16, 8);
        barrier(cmd, cut_mask, kGeneral, kGeneral, write, read);
        barrier(cmd, between, nothing, kGeneral, read, write);
        dispatch(cmd, interpolate, width, height);
        barrier(cmd, between, kGeneral, kGeneral, write, read);
        return true;
    }

    static VkSubmitInfo submission(Flight &f, unsigned i) {
        static constexpr VkPipelineStageFlags everything[2] = {VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT};
        VkSubmitInfo s = {VK_STRUCTURE_TYPE_SUBMIT_INFO};
        s.pWaitDstStageMask = everything;
        s.commandBufferCount = 1;
        s.pCommandBuffers = &f.cmd[i];
        s.signalSemaphoreCount = 1;
        s.pSignalSemaphores = &f.signal[i];
        return s;
    }

    bool wait_for(int fence, VkSemaphore semaphore, VkSemaphore *list, uint32_t *count) {
        if (fence < 0) return true;
        int fd = fcntl(fence, F_DUPFD_CLOEXEC, 0);
        if (fd < 0) return false;
        VkImportSemaphoreFdInfoKHR info = {VK_STRUCTURE_TYPE_IMPORT_SEMAPHORE_FD_INFO_KHR, nullptr, semaphore,
                                           VK_SEMAPHORE_IMPORT_TEMPORARY_BIT, VK_EXTERNAL_SEMAPHORE_HANDLE_TYPE_SYNC_FD_BIT, fd};
        if (import_fd(device, &info) != VK_SUCCESS) {
            close(fd);
            return false;
        }
        list[(*count)++] = semaphore;
        return true;
    }

    bool export_fd(VkSemaphore semaphore, int *fd) {
        VkSemaphoreGetFdInfoKHR info = {VK_STRUCTURE_TYPE_SEMAPHORE_GET_FD_INFO_KHR, nullptr, semaphore,
                                        VK_EXTERNAL_SEMAPHORE_HANDLE_TYPE_SYNC_FD_BIT};
        STAGE_TRY(get_fd(device, &info, fd));
        return true;
    }

    // 0 while it has not signalled.
    static int64_t signalled(int fence) {
        sync_fence_info points[4] = {};
        sync_file_info info = {};
        info.num_fences = 4;
        info.sync_fence_info = (uint64_t)(uintptr_t)points;
        if (ioctl(fence, SYNC_IOC_FILE_INFO, &info) || info.status != 1) return 0;
        uint64_t last = 0;
        for (uint32_t i = 0; i < info.num_fences && i < 4; ++i)
            if (points[i].timestamp_ns > last) last = points[i].timestamp_ns;
        return (int64_t)last;
    }

    void measure() {
        for (unsigned i = 0; i < kFlights; ++i) {
            Flight &f = flights[(flight + i) % kFlights];
            if (f.ready >= 0) {
                int64_t at = signalled(f.ready);
                if (at) {
                    int64_t lag = at > f.at ? at - f.at : 0;
                    lag_ns = lag > lag_ns ? lag : lag_ns - (lag_ns - lag) / 16;
                    close(f.ready);
                    f.ready = -1;
                }
            }
            if (!f.busy || vkGetFenceStatus(device, f.fence) != VK_SUCCESS) continue;
            f.busy = false;
            uint64_t times[2];
            uint32_t query = 2 * ((flight + i) % kFlights);
            if (vkGetQueryPoolResults(device, queries, query, 2, sizeof(times), times, sizeof(*times), VK_QUERY_RESULT_64_BIT)) continue;
            int64_t took = (int64_t)((double)(times[1] - times[0]) * tick);
            gpu_ns += gpu_ns ? (took - gpu_ns) / 16 : took;
        }
    }
};
} // namespace steamroid
#pragma clang diagnostic pop
