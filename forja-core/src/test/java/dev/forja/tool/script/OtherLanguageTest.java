package dev.forja.tool.script;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class OtherLanguageTest {

	@Test
	void spotsCodeTheSandboxCannotRun() {
		assertThat(CodeTools.otherLanguage("public class HelloWorld {\n  public static void main(String[] args) {\n    System.out.println(\"Hi\");\n  }\n}")).isEqualTo("Java");
		assertThat(CodeTools.otherLanguage("def soma(a, b):\n    return a + b\n\nprint(soma(1, 2))")).isEqualTo("Python");
		assertThat(CodeTools.otherLanguage("using System;\nConsole.WriteLine(\"Hi\");")).isEqualTo("C#");
	}

	@Test
	void leavesTypeScriptAlone() {
		assertThat(CodeTools.otherLanguage("function isCpf(c: string): boolean { return c.length === 11; }\nreturn isCpf(\"123\");")).isNull();
		assertThat(CodeTools.otherLanguage("class Pilha<T> { private itens: T[] = []; public push(x: T) { this.itens.push(x); } }\nreturn new Pilha<number>();")).isNull();
		assertThat(CodeTools.otherLanguage("const msg = 'Hello'; console.log(msg); return msg;")).isNull();
	}

}
