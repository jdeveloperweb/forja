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

	public synchronized void register(String name, String description, Object bean) {
		ToolCallback[] callbacks = MethodToolCallbackProvider.builder().toolObjects(bean).build().getToolCallbacks();
		this.toolsets.put(name, new Entry(name, description, List.of(callbacks), "code"));
	}

	/** A toolset made of ready callbacks, such as a tool made in the Studio ({@code source} http). */
	public synchronized void register(String name, String description, List<ToolCallback> callbacks, String source) {
		this.toolsets.put(name, new Entry(name, description, List.copyOf(callbacks), source));
	}

	public synchronized void remove(String name) {
		this.toolsets.remove(name);
	}

	public synchronized List<Entry> toolsets() {
		return List.copyOf(this.toolsets.values());
	}

	public synchronized boolean has(String toolset) {
		return this.toolsets.containsKey(toolset);
	}

	public synchronized List<ToolCallback> callbacks(List<String> names) {
		List<ToolCallback> callbacks = new ArrayList<>();
		for (String name : names) {
			Entry entry = this.toolsets.get(name);
			if (entry != null) {
				callbacks.addAll(entry.callbacks());
			}
		}
		return callbacks;
	}

	/** A toolset; {@code source} says where it comes from: code (a {@link Toolset} bean) or http (the Studio). */
	public record Entry(String name, String description, List<ToolCallback> callbacks, String source) {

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
