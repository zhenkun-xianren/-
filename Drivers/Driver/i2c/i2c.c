#include "i2c.h"
#include "delay.h"
#include "system.h"


static void IIC_SDA_On()
{
    sys_gpio_set(I2C_SCL_PORT,I2C_SCL_PIN,SYS_GPIO_MODE_OUT,SYS_GPIO_OTYPE_OD,SYS_GPIO_SPEED_MID,SYS_GPIO_PUPD_PU);
}
static void IIC_SDA_In()
{
    sys_gpio_set(I2C_SDA_PORT,I2C_SDA_PIN,SYS_GPIO_MODE_IN,0,0,SYS_GPIO_PUPD_PU);
}
static void SCL_H()
{
    I2C_SCL_PORT->BSRR = I2C_SCL_PIN;
	delay_ms(5);
	//HAL_GPIO_WritePin(I2C_SCL_PORT,I2C_SCL_PIN,GPIO_PIN_SET);
}
static void SDA_H()
{
    I2C_SDA_PORT->BSRR = I2C_SDA_PIN;
	delay_ms(5);
	//HAL_GPIO_WritePin(I2C_SDA_PORT,I2C_SDA_PIN,GPIO_PIN_SET);
}
static void SCL_L()
{
    I2C_SCL_PORT->BSRR = (I2C_SCL_PIN<<16);
	//HAL_GPIO_WritePin(I2C_SCL_PORT,I2C_SCL_PIN,GPIO_PIN_RESET);
	delay_ms(5);
}
static void SDA_L()
{
    I2C_SDA_PORT->BSRR = (I2C_SDA_PIN<<16);
	delay_ms(5);
	//HAL_GPIO_WritePin(I2C_SDA_PORT,I2C_SDA_PIN,GPIO_PIN_RESET);
}

static uint8_t SDA_Read()
{
    if(I2C_SDA_PORT->IDR&I2C_SDA_PIN)return 1;
    else return 0;
}
/**
 * @brief I2C引脚初始化
 * 
 * @param 1 无
 * @return 无
 */

void I2C_Init(void)
{
	I2C_CLK_ENABLE();
    sys_gpio_set(I2C_SCL_PORT,I2C_SCL_PIN,SYS_GPIO_MODE_OUT,SYS_GPIO_OTYPE_OD,SYS_GPIO_SPEED_MID,0);
    sys_gpio_set(I2C_SDA_PORT,I2C_SDA_PIN,SYS_GPIO_MODE_OUT,SYS_GPIO_OTYPE_OD,SYS_GPIO_SPEED_MID,0);
	SCL_H();
	SDA_H();
}
/**
 * @brief I2C开始信号
 * 
 * @param 1 无
 * @return 无
 */

void IIC_Start()//产生开始信号
{
	IIC_SDA_On();//输出模式
	SCL_H();
	SDA_H();
	delay_us(2);
	SDA_L();
	delay_us(2);
	SCL_L();
}

/**
 * @brief I2C停止信号
 * 
 * @param 1 无
 * @return 无
 */
void IIC_Stop()//产生结束信号
{
	IIC_SDA_On();//输出模式
	SCL_L();
	SDA_L();
	delay_us(2);
	SCL_H();
	delay_us(2);
	SDA_H();
	delay_us(2);
}

void IIC_Ack()//应答模式，SCL高电平时，SDA=0为应答
{
	SCL_L();
	IIC_SDA_On();//输出模式
	SDA_L();
	/*SCL__---
	 *
	 *SDA_____
	 *传输数据0
	*/
	delay_us(2);
	SCL_H();
	delay_us(2);
	SCL_L();
}

/**
 * @brief 发送应答函数
 * 
 * @param 1 无
 * @return 无
 */

void IIC_NAck()
{
	SCL_L();
	IIC_SDA_On();
	SDA_H();
	/*SCL__---
	 *
	 *SDA-----
	 *传输数据1
	*/
	delay_us(2);
	SCL_H();
	delay_us(2);
	SCL_L();
}

/**
 * @brief 等待一个应答信号
 * 
 * @param 1 无
 * @return 0 接收到应答 1 等待超时
 */
uint8_t IIC_Wait_Ack()
{
	uint8_t ucErrTime=0;
	IIC_SDA_In();
	SCL_H();
	while(SDA_Read())
	{
		ucErrTime++;
		if(ucErrTime>250)
		{
			IIC_Stop();
			return 1;
		}
	}
	SCL_L();
	return 0;
}

/**
 * @brief I2c发送字节函数
 * 
 * @param 1 要发送的字节
 * @return 无
 */
void IIC_Send_Byte(uint8_t data)
{
	uint8_t i,txd;
	IIC_SDA_On();
	SCL_L();//拉低时钟线，选择传输的SDA电平，因为数据传输需要在SCL低电平时改变，高电平时输出
	for(i=0;i<8;i++)
	{
		txd=(data&0x80)>>7;//把最高位取出来
		data<<=1;
		if(txd)
			SDA_H();
		else
			SDA_L();
		delay_us(2);
		SCL_H();//开始传输
		delay_us(2);
		SCL_L();
		delay_us(2);
	}
}

/**
 * @brief 接收一个字节
 * 
 * @param 1 是否需要应当 1需要 0不需要
 * @return 接收到的字节
 */
uint8_t IIC_Receive_Byte(uint8_t ack)//方便理解，逻辑和从机应答相反，1为应答 0为非应答
{
	uint8_t i,recevie=0;
	IIC_SDA_In();
	for(i=0;i<8;i++)
	{
		SCL_L();
		delay_us(2);
		SCL_H();
		recevie<<=1;
		recevie+=SDA_Read();
		delay_us(2);
	}
	if(ack)
		IIC_Ack();
	else
		IIC_NAck();
	return recevie;
}






