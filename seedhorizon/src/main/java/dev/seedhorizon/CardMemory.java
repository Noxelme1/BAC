package dev.seedhorizon;

import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.vma.Vma;
import org.lwjgl.util.vma.VmaBudget;
import org.lwjgl.vulkan.EXTMemoryBudget;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK11;
import org.lwjgl.vulkan.VkExtensionProperties;
import org.lwjgl.vulkan.VkPhysicalDevice;
import org.lwjgl.vulkan.VkPhysicalDeviceMemoryBudgetPropertiesEXT;
import org.lwjgl.vulkan.VkPhysicalDeviceMemoryProperties2;

/** How much room the graphics card has left with Vulkan. Asks the driver only; nothing has to be switched on for that. Render thread. */
public final class CardMemory {
	private static VkPhysicalDevice card;
	private static boolean tells;
	/** The game's own allocator. */
	private static long keeper;

	private CardMemory() {}

	public static void found(VkPhysicalDevice device, long allocator) {
		keeper = allocator;
		if (device == card) return;
		card = device;
		tells = false;
		if (device.getCapabilities().vkGetPhysicalDeviceMemoryProperties2 == 0) return;
		int[] n = new int[1];
		if (VK10.vkEnumerateDeviceExtensionProperties(device, (String) null, n, null) != VK10.VK_SUCCESS) return;
		// There are hundreds, too many for the stack.
		var all = VkExtensionProperties.calloc(n[0]);
		try {
			VK10.vkEnumerateDeviceExtensionProperties(device, (String) null, n, all);
			for (var e : all) tells |= e.extensionNameString().equals(EXTMemoryBudget.VK_EXT_MEMORY_BUDGET_EXTENSION_NAME);
		} finally {
			all.free();
		}
	}

	/** The game keeps what was given back to it for the next time. For the driver that still counts as used. */
	private static long kept(MemoryStack stack, int heap, int heaps) {
		if (keeper == 0) return 0;
		var all = VmaBudget.calloc(heaps, stack);
		Vma.vmaGetHeapBudgets(keeper, all);
		var s = all.get(heap).statistics();
		return Math.max(0, s.blockBytes() - s.allocationBytes());
	}

	/** For tests: what all kinds of memory of the card hold for the game, and how much of it is in use, in MB. */
	public static String all() {
		if (keeper == 0) return "";
		try (var stack = MemoryStack.stackPush()) {
			var all = VmaBudget.calloc(16, stack);
			Vma.vmaGetHeapBudgets(keeper, all);
			var s = new StringBuilder();
			for (int i = 0; i < 16; i++) if (all.get(i).statistics().blockBytes() > 0) s.append(" kind ").append(i).append(": ").append(all.get(i).statistics().allocationBytes() >> 20).append(" of ").append(all.get(i).statistics().blockBytes() >> 20);
			return s.toString();
		}
	}

	/** Bytes the game may still use, or -1 if the driver does not tell. */
	static long free() {
		if (!tells) return -1;
		try (var stack = MemoryStack.stackPush()) {
			var budget = VkPhysicalDeviceMemoryBudgetPropertiesEXT.calloc(stack).sType$Default();
			var all = VkPhysicalDeviceMemoryProperties2.calloc(stack).sType$Default().pNext(budget.address());
			VK11.vkGetPhysicalDeviceMemoryProperties2(card, all);
			var m = all.memoryProperties();
			int best = -1;
			for (int i = 0; i < m.memoryHeapCount(); i++) if ((m.memoryHeaps(i).flags() & VK10.VK_MEMORY_HEAP_DEVICE_LOCAL_BIT) != 0 && (best < 0 || m.memoryHeaps(i).size() > m.memoryHeaps(best).size())) best = i;
			return best < 0 || budget.heapBudget(best) == 0 ? -1 : Math.max(0, budget.heapBudget(best) - budget.heapUsage(best)) + kept(stack, best, m.memoryHeapCount());
		}
	}
}
