package net.coderbot.iris.shaderpack;

import org.joml.Vector2f;
import org.joml.Vector3i;
import org.joml.Vector4f;

import java.util.function.Consumer;
import java.util.function.IntConsumer;

public interface DirectiveHolder {
	void acceptUniformDirective(String name, Runnable onDetected);
	void acceptCommentStringDirective(String name, Consumer<String> consumer);
	void acceptCommentIntDirective(String name, IntConsumer consumer);
	void acceptCommentFloatDirective(String name, Consumer<Float> consumer);
	void acceptConstBooleanDirective(String name, Consumer<Boolean> consumer);
	void acceptConstStringDirective(String name, Consumer<String> consumer);
	void acceptConstIntDirective(String name, IntConsumer consumer);
	void acceptConstFloatDirective(String name, Consumer<Float> consumer);
	void acceptConstVec2Directive(String name, Consumer<Vector2f> consumer);
	void acceptConstIVec3Directive(String name, Consumer<Vector3i> consumer);
	void acceptConstVec4Directive(String name, Consumer<Vector4f> consumer);
}
