#ifndef __STEPMOTOR_H
#define	__STEPMOTOR_H

#include "main.h"

/*****************辰哥单片机设计******************
											STM32
 * 文件			:	28BYJ-48步进电机h文件                   
 * 版本			: V1.0
 * 日期			: 2024.8.31
 * MCU			:	STM32F103C8T6
 * 接口			:	见代码							
 * BILIBILI	:	辰哥单片机设计
 * CSDN			:	辰哥单片机设计
 * 作者			:	辰哥

**********************BEGIN***********************/


/***************根据自己需求更改****************/
// 步进电机 GPIO宏定义

#define	MOTOR_CLK				RCC_APB2Periph_GPIOB

#define MOTOR_A 				GPIO_PIN_12
#define MOTOR_B 				GPIO_PIN_13
#define MOTOR_C 				GPIO_PIN_14
#define MOTOR_D 				GPIO_PIN_15
#define MOTOR_PROT 				GPIOB

#define MOTOR_A_HIGH HAL_GPIO_WritePin(MOTOR_PROT,MOTOR_A ,1)
#define MOTOR_A_LOW  HAL_GPIO_WritePin(MOTOR_PROT,MOTOR_A ,0)

#define MOTOR_B_HIGH HAL_GPIO_WritePin(MOTOR_PROT,MOTOR_B ,1)
#define MOTOR_B_LOW  HAL_GPIO_WritePin(MOTOR_PROT,MOTOR_B ,0)

#define MOTOR_C_HIGH HAL_GPIO_WritePin(MOTOR_PROT,MOTOR_C ,1)
#define MOTOR_C_LOW  HAL_GPIO_WritePin(MOTOR_PROT,MOTOR_C ,0)

#define MOTOR_D_HIGH HAL_GPIO_WritePin(MOTOR_PROT,MOTOR_D ,1)
#define MOTOR_D_LOW  HAL_GPIO_WritePin(MOTOR_PROT,MOTOR_D ,0)

extern uint16_t motor_speed;

/*********************END**********************/

void MOTOR_Init(void);
void MOTOR_Rhythm_4_1_4(uint8_t step,uint8_t dly);
void MOTOR_Direction(uint8_t dir,uint8_t num,uint8_t dly);
void MOTOR_Direction_Angle(uint8_t dir,uint8_t num,uint16_t angle,uint8_t dly);
void MOTOR_STOP(void);
void Motor_Run_Angle(uint8_t dir , uint16_t angle);
void Motor_Run(uint8_t dir);

#endif



