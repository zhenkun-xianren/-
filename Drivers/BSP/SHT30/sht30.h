#ifndef __SHT30_H
#define	__SHT30_H

#include "main.h"
#include "delay.h"

/*****************辰哥单片机设计******************
											STM32
 * 文件			:	SHT30温湿度传感器h文件                   
 * 版本			: V1.0
 * 日期			: 2024.9.9
 * MCU			:	STM32F103C8T6
 * 接口			:	见代码							
 * BILIBILI	:	辰哥单片机设计
 * CSDN			:	辰哥单片机设计
 * 作者			:	辰哥

**********************BEGIN***********************/

struct SHT30
{
	int temperature;
	uint16_t humidity;	
};


/***************根据自己需求更改****************/
// CSHT30 GPIO宏定义

#define 	SHT30_IIC_PORT									GPIOB
#define 	SHT30_IIC_SDA_PIN								GPIO_PIN_7	
#define 	SHT30_IIC_SCL_PIN								GPIO_PIN_6

//IO操作函数	 
#define  SHT30_IIC_SDA_H   			HAL_GPIO_WritePin(SHT30_IIC_PORT,SHT30_IIC_SDA_PIN,1)
#define  SHT30_IIC_SDA_L   			HAL_GPIO_WritePin(SHT30_IIC_PORT,SHT30_IIC_SDA_PIN,0)
				 
#define  SHT30_IIC_SCL_H   			HAL_GPIO_WritePin(SHT30_IIC_PORT,SHT30_IIC_SCL_PIN,1)
#define  SHT30_IIC_SCL_L   			HAL_GPIO_WritePin(SHT30_IIC_PORT,SHT30_IIC_SCL_PIN,0) 

#define SHT30_READ_SDA  			HAL_GPIO_ReadPin(SHT30_IIC_PORT, SHT30_IIC_SDA_PIN) 		//输入SDA 

/*********************END**********************/

#define SHT30_ADDR (uint8_t)(0x44<<1) //sht30 i2c地址，ADDR管脚接低电平时为0x44,接高电平为0x45

//SHT30命令
#define SHT30_READ_HUMITURE (uint16_t)0x2c06  //读温湿度

//CRC多项式
#define POLYNOMIAL 0x31 // X^8 + X^5 + X^4 + 1

#define u8 uint8_t

//SHT30

void SHT30_Init(void);
void SHT30_IIC_SDA_IN(void);
void SHT30_IIC_SDA_OUT(void);
	

void SHT30_IIC_Init(void);
void SHT30_IIC_start(void); 
void SHT30_IIC_stop(void);
uint8_t SHT30_IIC_Get_ack(void);
void SHT30_IIC_ACK(void);
void SHT30_IIC_NACK(void);
void SHT30_IIC_write_byte(uint8_t Data);
uint8_t SHT30_IIC_read_byte(uint8_t ack);
void SHT30_Task(void*param);


/**********************************
函数声明
**********************************/
unsigned char SHT3X_CRC(uint8_t *data, uint8_t len);
void SHT30_CMD(uint16_t cmd);
u8 SHT30_Read_Humiture(int *temp,uint16_t *humi);


#endif



