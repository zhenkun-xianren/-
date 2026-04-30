#include "dhx711.h"
#include "delay.h"
#include "stdio.h"

#ifdef OS_FREERTOS
	#include "FreeRTOS.h"
	#include "task.h"
#endif

/**************************用户头文件间区域**************************** */
#include "esp_01s.h"





/********************************************************************* */


float Weights=100.0;  //100g
int32_t Weights_100=8643860;  //100g

/*****************辰哥单片机设计******************
											STM32
 * 文件			:	HX711电子秤模块c文件                   
 * 版本			: V1.0
 * 日期			: 2024.9.11
 * MCU			:	STM32F103C8T6
 * 接口			:	见代码							
 * BILIBILI	:	辰哥单片机设计
 * CSDN			:	辰哥单片机设计
 * 作者			:	辰哥

**********************BEGIN***********************/

/**
  * @brief  PM25初始化程序
  * @param  无
  * @retval 无
  */
 //GPIO得是中等速度！！！！
void HX711_Init(void)
{
  GPIO_InitTypeDef GPIO_InitStruct = {0};

  /* GPIO Ports Clock Enable */
  __HAL_RCC_GPIOD_CLK_ENABLE();
  __HAL_RCC_GPIOA_CLK_ENABLE();
  __HAL_RCC_GPIOB_CLK_ENABLE();
  __HAL_RCC_GPIOC_CLK_ENABLE();

  /*Configure GPIO pin Output Level */
  HAL_GPIO_WritePin(HX711_SCK_GPIO_PORT, HX711_SCK_GPIO_PIN, GPIO_PIN_RESET);

  /*Configure GPIO pin : PA0 */
  GPIO_InitStruct.Pin = HX711_SCK_GPIO_PIN;
  GPIO_InitStruct.Mode = GPIO_MODE_OUTPUT_PP;
  GPIO_InitStruct.Pull = GPIO_NOPULL;
  GPIO_InitStruct.Speed = GPIO_SPEED_FREQ_MEDIUM;
  HAL_GPIO_Init(HX711_SCK_GPIO_PORT, &GPIO_InitStruct);

  /*Configure GPIO pin : PA1 */
  GPIO_InitStruct.Pin = HX711_DT_GPIO_PIN;
  GPIO_InitStruct.Mode = GPIO_MODE_INPUT;
  GPIO_InitStruct.Pull = GPIO_PULLUP;
  HAL_GPIO_Init(HX711_DT_GPIO_PORT, &GPIO_InitStruct);
	
	HAL_GPIO_WritePin(HX711_SCK_GPIO_PORT,HX711_SCK_GPIO_PIN,0);//初始值得为0
}
	
unsigned long HX711_GetData(void)
{
		unsigned long Count;
		unsigned char i;
		HX711_SCK_L;
		delay_us(1);
		Count=0;
		while(HX711_DT);
		for (i=0;i<24;i++)
	 {
				HX711_SCK_H;
				delay_us(1);
				Count=Count<<1;
				HX711_SCK_L;
				delay_us(1);
				if(HX711_DT) Count++;
		}
		HX711_SCK_H;
		delay_us(1);
		Count=Count^0x800000;//最高位取反，其他位不变
	                      //在HX71芯片中，count是一个32位的有符号整数，用于存储称重传感器的读数。
	                      //当count的最高位为1时，表示读数为负数，而HX711芯片不支持负数的读数。
	                      //因此，为了将负数转换为正数，需要将count的最高位取反，即将count与0x800000进行异或操作。
                          //具体来说，0x800000的二进制表示为100000000000000000000000，与count进行异或操作后，
	                      //可以将count的最高位从1变为0，从而得到对应的正数读数。
		HX711_SCK_L;
		delay_us(1);
		
		return(Count);
}


void HX711_Task(void *parameters)
{
  	int value;
	float weight;
	int32_t reset;
	reset = HX711_GetData();
  	while(1)
  	{
		value = HX711_GetData();
		weight=(float)(value-reset)*Weights*16/(float)(Weights_100-reset);
		printf("weight=%4.1f\r\n",weight);
		if(weight<0)weight=0;
		//ESP01S_RequestSend(WEIGHT_PARAM,(int)weight,pdMS_TO_TICKS(0));
		vTaskDelay(1000/portTICK_PERIOD_MS);
  	}
}

