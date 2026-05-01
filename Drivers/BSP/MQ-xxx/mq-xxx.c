#include "mq-xxx.h"
#include "math.h"
#include "adc.h"
#include "stdio.h"
#include "delay.h"
/*********************用户头文件开始******************* */

#include "esp_01s.h"

/*********************************&******************* */

#ifdef OS_FREERTOS
#include "freeRTOS.h"
#include "task.h"
#include "queue.h"

QueueHandle_t xQueue_Mq_XXX;


#endif

extern float adc1_channel_value[];

struct MQ_XXX mq_val;

static float  Measured_value_conversion(float val)
{
    float vol = val/3.3*5;
    float RS = (5.0-vol)/(vol*0.5);
    float R0 = 6.64;
    float ppm = pow(11.5428*R0/RS,0.6549f);
    return ppm;
}

void Get_Mq_XXX_Value(void)
{
    mq_val.mq_135 = adc_get_result(MQ_135_Channel);
    //mq_val.mq_5 = adc_get_result(MQ_5_Channel);
}

void MQ_XXX_Test(void)
{
	while(1)
	{
		Get_Mq_XXX_Value();
		printf("MQ_135:%f\r\n",mq_val.mq_135);
	//	printf("MQ_5:%f\r\n",mq_val.mq_5);
		delay_ms(1000);
	}
}
float a_test;
#ifdef OS_FREERTOS
void Mq_XXX_Task(void *pvParameters)
{
    struct MQ_XXX mq_val;
    TickType_t lastWakeTime = xTaskGetTickCount();
    uint32_t cnt = 0;
    for ( ; ; )
    {
        adc1_channel_value[0] = (float)adc_get_result(MQ_135_Channel)/4096*3.3;
		mq_val.mq_135 = Measured_value_conversion(adc1_channel_value[0]);
        adc1_channel_value[0] = (float)adc_get_result(MQ_135_Channel)/4096*3.3;
		mq_val.mq_135 = Measured_value_conversion(adc1_channel_value[0]);
        mq_val.mq_135 = Measured_value_conversion(mq_val.mq_135);
		if(xQueueSend(xQueue_Mq_XXX, &mq_val, portMAX_DELAY) != pdPASS){
            printf("xQueue_Mq_XXX send fail\r\n");
        }
		

        vTaskDelayUntil(&lastWakeTime, pdMS_TO_TICKS(1000));
    }   
}
#endif
