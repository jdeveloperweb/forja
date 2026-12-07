package dev.forja.tool;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.method.MethodToolCallbackProvider;
import org.springframework.aop.support.AopUtils;
import org.springframework.context.ApplicationContext;
import org.springframework.core.annotation.AnnotationUtils;

/**
 * Every toolset the application provides, found from the beans annotated with
 * {@link Toolset}.
 */
public class ToolCatalog {

	private final Map<String, Entry> toolsets = new LinkedHashMap<>();

	public ToolCatalog(ApplicationContext context) {
		context.getBeansWithAnnotation(Toolset.class).values().forEach(bean -> {
			Toolset toolset = AnnotationUtils.findAnnotation(AopUtils.getTargetClass(bean), Toolset.class);
			register(toolset.name(), toolset.description(), bean);
		});
	}

	public void register(String name, String description, Object bean) {
		ToolCallback[] callbacks = MethodToolCallbackProvider.builder().toolObjects(bean).build().getToolCallbacks();
		this.toolsets.put(name, new Entry(name, description, List.of(callbacks)));
	}

	public List<Entry> toolsets() {
		return List.copyOf(this.toolsets.values());
	}

	public boolean has(String toolset) {
		return this.toolsets.containsKey(toolset);
	}

	public List<ToolCallback> callbacks(List<String> names) {
		List<ToolCallback> callbacks = new ArrayList<>();
		for (String name : names) {
			Entry entry = this.toolsets.get(name);
			if (entry != null) {
				callbacks.addAll(entry.callbacks());
			}
		}
		return callbacks;
	}

	public record Entry(String name, String description, List<ToolCallback> callbacks) {

		public List<ToolInfo> tools() {
			return this.callbacks.stream()
				.map(c -> new ToolInfo(c.getToolDefinition().name(), c.getToolDefinition().description()))
				.toList();
		}

	}

	public record ToolInfo(String name, String description) {

		public static List<ToolInfo> of(ToolCallback... callbacks) {
			return Arrays.stream(callbacks)
				.map(c -> new ToolInfo(c.getToolDefinition().name(), c.getToolDefinition().description()))
				.toList();
		}

	}

}
