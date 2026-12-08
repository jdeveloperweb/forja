package dev.forja.tool.script;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

class ScriptRuntimeTest {

	static final ScriptRuntime rt = new ScriptRuntime();

	@AfterAll
	static void close() {
		rt.close();
	}

	static ScriptHost host() {
		return new ScriptHost("t", n -> "s3cr3t", null, (n, a) -> "{\"called\":\"" + n + "\"}", (p, m, s) -> "echo:" + p);
	}

	static final String CODE = """
			interface Money { amount: number; currency: string }
			toolset({ description: "Test kit" });
			tool({
			  name: "double",
			  description: "Doubles a number",
			  params: { n: "number: the number", label: { type: "string", optional: true, enum: ["a", "b"] } },
			  run({ n, label }: { n: number; label?: string }): Money {
			    log("doubling", n);
			    return { amount: n * 2, currency: label ?? "none" };
			  },
			});
			tool({
			  name: "later",
			  description: "Async with await",
			  run: async () => {
			    const x: string = await Promise.resolve("ok");
			    const t = tools.call("now", {});
			    return x + " " + t.called + " " + secret("K") + " " + ask("hi");
			  },
			});
			tool({ name: "boom", description: "fails", run() { throw new Error("broken on purpose"); } });
			tool({ name: "loop", description: "never ends", run() { while (true) {} } });
			tool({ name: "escape", description: "tries Java", run() { return typeof Java + " " + typeof require + " " + typeof process; } });
			""";

	@Test
	void declares() {
		var d = rt.declare("kit", CODE);
		assertThat(d.description()).isEqualTo("Test kit");
		assertThat(d.tools()).extracting(ScriptRuntime.Fn::name).containsExactly("double", "later", "boom", "loop", "escape");
		var p = d.tools().get(0).params();
		assertThat(p.get(0).type()).isEqualTo("number");
		assertThat(p.get(0).required()).isTrue();
		assertThat(p.get(1).required()).isFalse();
		assertThat(p.get(1).enumValues()).containsExactly("a", "b");
	}

	@Test
	void runs() {
		var o = rt.run("kit", CODE, "double", "{\"n\":21}", host(), Duration.ofSeconds(10));
		assertThat(o.error()).isNull();
		assertThat(o.result()).isEqualTo("{\"amount\":42,\"currency\":\"none\"}");
		assertThat(o.logs()).containsExactly("info doubling 21");
	}

	@Test
	void awaits() {
		var o = rt.run("kit", CODE, "later", "{}", host(), Duration.ofSeconds(10));
		assertThat(o.error()).isNull();
		assertThat(o.result()).isEqualTo("ok now s3cr3t echo:hi");
	}

	@Test
	void failsWithLine() {
		var o = rt.run("kit", CODE, "boom", "{}", host(), Duration.ofSeconds(10));
		assertThat(o.error()).contains("broken on purpose");
		assertThat(o.line()).isEqualTo(21);
	}

	@Test
	void stopsLoops() {
		var o = rt.run("kit", CODE, "loop", "{}", host(), Duration.ofSeconds(2));
		assertThat(o.error()).contains("took too long");
	}

	@Test
	void sandboxed() {
		var o = rt.run("kit", CODE, "escape", "{}", host(), Duration.ofSeconds(10));
		assertThat(o.result()).isEqualTo("undefined undefined undefined");
	}

	@Test
	void badTypescript() {
		assertThatThrownBy(() -> rt.declare("x", "tool({ name: 'a', run() { return 1 + ; } })"))
			.isInstanceOf(ScriptRuntime.ScriptException.class);
	}

	@Test
	void noCallsAtLoad() {
		assertThatThrownBy(() -> rt.declare("x", "http.get('https://example.com'); tool({name:'a', run(){}})"))
			.hasMessageContaining("only inside run()");
	}

}
