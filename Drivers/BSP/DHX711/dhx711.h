#ifndef __DHX711_H
#define __DHX711_H

#include "main.h"

#define 	HX711_SCK_GPIO_PORT							GPIOB
#define 	HX711_SCK_GPIO_PIN							GPIO_PIN_11
#define 	HX711_DT_GPIO_PORT							GPIOB
#define 	HX711_DT_GPIO_PIN							GPIO_PIN_10
/*********************END**********************/

#define HX711_SCK_H				HAL_GPIO_WritePin(HX711_SCK_GPIO_PORT,HX711_SCK_GPIO_PIN,1);
#define HX711_SCK_L				HAL_GPIO_WritePin(HX711_SCK_GPIO_PORT,HX711_SCK_GPIO_PIN,0);
#define HX711_DT				HAL_GPIO_ReadPin(HX711_DT_GPIO_PORT,HX711_DT_GPIO_PIN)



void HX711_Init(void);
void HX711_Task(void *parameters);
unsigned long HX711_GetData(void);

#endif