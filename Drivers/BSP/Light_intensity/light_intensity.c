#include "light_intensity.h"
#include "adc.h"
#include "stdio.h"

#ifdef OS_FREERTOS

#include "FreeRTOS.h"
#include "task.h"
#include "stdio.h"
#include "queue.h"
#include "esp_01s.h"

QueueHandle_t xQueueLightIntensity;
QueueHandle_t xQueueHumi;

#endif


void Light_Intensity_Init(void)
{
    adc_init();
}

uint16_t Get_Light_Intensity(void)
{
    return adc_get_result(LIGHT_AdcChannel);
}
uint16_t Get_Humidity(void)
{
    return adc_get_result(HUMIDITY_AdcChannel);
}



extern uint16_t co2_value; //CO2浓度

void light_intensity_Task(void*param)
{
	TickType_t lastWakeTime = xTaskGetTickCount();
	uint32_t cnt = 0;
    uint16_t light_value;
	uint16_t humidity_value;
	while(1)
	{
		light_value = (float)Get_Light_Intensity()/4096*100;
		humidity_value = 100 - (float)Get_Humidity()/40.95;
		 if(xQueueSend(xQueueLightIntensity, &light_value, 0) != pdPASS){
			//printf("Failed to send data to queue\r\n");
		}
		if (xQueueSend(xQueueHumi, &humidity_value, 0) != pdPASS){
	   		//printf("Failed to send data to queue\r\n");
		}
		if((cnt++)%5==0)
		{
			ESP01S_RequestSend(LIGHT_PARAM,light_value,pdMS_TO_TICKS(0));
			ESP01S_RequestSend(T_HUMI_PARAM,humidity_value,pdMS_TO_TICKS(0));	
			ESP01S_RequestSend(CO2_PARAM,co2_value,pdMS_TO_TICKS(0));
		}

		
		/*测试程序开始*/
		//printf("SHT30	Temp:%d,Humi:%d\r\n",sht30_value.temperature,sht30_value.humidity);
		/*测试程序结束*/
		
		vTaskDelayUntil(&lastWakeTime, pdMS_TO_TICKS(1000));
	}
}
