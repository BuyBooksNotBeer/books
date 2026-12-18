package org.recolo;


import java.util.function.Function;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Swagger URL is: http://localhost:8080/swagger-ui/index.html
 * 
 * ETrade OAuth Login: http://localhost:8080/login
 */
@SpringBootApplication
public class AppMain  
{
    
    public static Logger logger = LoggerFactory.getLogger(AppMain.class);
    
    public static void main(String[] args)
    {
        System.out.println("Hello World - Starting SpringBoot AppMain");
        logger.info("Hello World - Starting SpringBoot AppMain");
        
        SpringApplication.run(AppMain.class, args);
    }
    
    class StringConsumer
    {
        public void test()
        {
            Function<String, String> modifer = str -> str.toUpperCase();
            modifer.apply(null);
        }
    }
    
    
}
