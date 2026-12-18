package com.cloudvault;

import com.cloudvault.service.MinioService;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@SpringBootTest
@ActiveProfiles("test")
class CloudvaultApplicationTests {

	@MockitoBean(name = "deepSeekChatModel")
	private ChatModel deepSeekChatModel;

	@MockitoBean
	private MinioService minioService;

	@Test
	void contextLoads() {
	}

}
