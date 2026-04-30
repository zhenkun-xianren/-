#include "led.h"
#include "system.h"

//AT+MQTTPUB=0,"$sys/mvj17wslm4/ESP32_S3/thing/property/post","{\"id\":\"123\"\,\"params\":{\"temp\":{\"value\":21\}\}}",0,0
//AT+MQTTPUB=0,"$sys/mvj17wslm4/ESP32_S3/thing/property/post","{\"id\":\"123\\",\"params\":{\"temp\":{\"value\":21\}\}}",0,0

void LED_Init(void)
{
    LED_CLOCK_ENABKE();
    sys_gpio_set(LED_PORT,LED_PIN,SYS_GPIO_MODE_OUT,SYS_GPIO_OTYPE_PP,SYS_GPIO_SPEED_LOW,SYS_GPIO_PUPD_PD);
}

