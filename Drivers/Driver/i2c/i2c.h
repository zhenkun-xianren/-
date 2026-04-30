#ifndef __I2C_H
#define __I2C_H

#include "main.h"

#define I2C_CLK_ENABLE() (RCC->APB2ENR |= RCC_APB2ENR_IOPBEN)
#define I2C_SDA_PORT    GPIOB
#define I2C_SCL_PORT    GPIOB
#define I2C_SDA_PIN     GPIO_PIN_7
#define I2C_SCL_PIN     GPIO_PIN_6

void I2C_Init(void);
void IIC_Start();
void IIC_Stop();
void IIC_Ack();
void IIC_NAck();
uint8_t IIC_Wait_Ack();
void IIC_Send_Byte(uint8_t data);
uint8_t IIC_Receive_Byte(uint8_t ack);


#endif

