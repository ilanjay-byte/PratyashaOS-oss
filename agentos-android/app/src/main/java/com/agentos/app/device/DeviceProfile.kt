package com.agentos.app.device

/**
 * Per-device hardware-capability config — AGENTOS_F34_DEVICE_PLAN.md Phase 3's locked
 * architecture decision: the AI Runtime and Native Capabilities layers read this at
 * init instead of hardcoding a single hardware profile. Deliberately minimal per that
 * decision's own instruction ("resist the urge to over-specify fields for capabilities
 * no device has yet") — exactly the five fields named there, nothing more.
 *
 * [aiDelegateId] is honest about what Phase 2's real-hardware research found, not
 * aspirational: `"cpu"` for every device today, since NNAPI has no backend in this
 * project's vendored llama.cpp at all (confirmed via the upstream feature-request
 * issue, not assumed) and the Vulkan GPU path hit a real, still-open build blocker.
 * This field exists so that if a real acceleration path is unblocked later, it's a
 * config change here, not a hardcoded assumption scattered through the AI Runtime.
 */
data class DeviceProfile(
    val version: Int,
    val deviceModel: String,
    val aiDelegateId: String,
    val sensorChannels: List<String>,
    val cameraProfileId: String,
    val ramCeilingMb: Int,
)
