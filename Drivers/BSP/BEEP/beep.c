#include "beep.h"
#include "system.h"
#include "stdio.h"

#ifdef OS_FREERTOS
    #include "FreeRTOS.h"
    #include "task.h"
    #include "stdio.h"
    #include "queue.h"
#endif
QueueHandle_t xBeepQueue;
uint16_t beep_flag = 0;
uint16_t a_flag = 0;
void beep_init(void)
{
    BEEP_CLK_ENABLE();
    sys_gpio_set(BEEP_PORT, BEEP_PIN,SYS_GPIO_MODE_OUT,SYS_GPIO_OTYPE_PP,SYS_GPIO_SPEED_MID,0);
    beep_off();
}
void beep_on(void)
{
    sys_gpio_pin_set(BEEP_PORT, BEEP_PIN,1);
}
void beep_off(void)
{
    sys_gpio_pin_set(BEEP_PORT, BEEP_PIN,0);
}
void beeo_trg(void)
{
    sys_gpio_pin_trg(BEEP_PORT,BEEP_PIN );
}

void Beep_Task(void*param)
{
	uint8_t flag;
	TickType_t lastWakeTime = xTaskGetTickCount();
	while(1)
	{
		if (xQueueReceive(xBeepQueue, &flag, portMAX_DELAY) == pdPASS)
		{
		
		}
//		if (xQueueSend(xBeepQueue, &flag, portMAX_DELAY) != pdPASS){
//		
//		}
		beep_on();
		vTaskDelay(100);
		beep_off();
	}
}


