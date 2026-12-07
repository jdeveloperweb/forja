package dev.forja.vision;

import java.util.List;

import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.content.Media;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

/**
 * The eyes of the agent: a multimodal model that may not call tools itself, used as a
 * tool by the model that can.
 */
public class VisionTools {

	private final ChatModel vision;

	private final List<Media> images;

	public VisionTools(ChatModel vision, List<Media> images) {
		this.vision = vision;
		this.images = images;
	}

	@Tool(description = "Look at the image(s) the user attached to this message and answer a question about them. Use it whenever the user sends a picture.")
	public String lookAtImage(@ToolParam(description = "what you want to know about the image, e.g. 'describe it' or 'what is the total on this receipt?'") String question) {
		if (this.images.isEmpty()) {
			return "The user did not attach any image to this message.";
		}
		UserMessage message = UserMessage.builder()
			.text(question + "\nAnswer factually and briefly. Transcribe any relevant text you see.")
			.media(this.images)
			.build();
		return this.vision.call(new Prompt(message)).getResult().getOutput().getText();
	}

}
