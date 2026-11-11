package com.dosirock;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan // @ConfigurationProperties가 붙은 클래스를 찾아 application.yaml 설정값을 연결
public class DosirockApplication {

	public static void main(String[] args) {
		SpringApplication.run(DosirockApplication.class, args);
	}

}
