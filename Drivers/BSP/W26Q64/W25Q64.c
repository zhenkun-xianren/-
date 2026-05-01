#include "MySPI.h"
#include "W25Q64_Ins.h"
#include "W25Q64.h"
#include "malloc.h"
#include "sht30.h"
#include "lora.h"

#ifdef OS_FREERTOS
#include "FreeRTOS.h"
#include "task.h"
#include "stdio.h"
#include "queue.h"
#include "timers.h"

QueueHandle_t W25Q64_Queue;
TimerHandle_t xW25Q64_sendtimer;

#endif


uint8_t MID;							//定义用于存放MID号的变量
uint16_t DID;							//定义用于存放DID号的变量

void W25Q64_sendtimer_callback(void*param)
{
    uint8_t valueToSend = W25Q64_WRITESTO_DATA;
	xQueueSend(W25Q64_Queue, &valueToSend, 5000);
}

/**
  * 函    数：W25Q64初始化
  * 参    数：无
  * 返 回 值：无
  */
void W25Q64_Init(void)
{
	MySPI_Init();					//先初始化底层的SPI
}

/**
  * 函    数：MPU6050读取ID号
  * 参    数：MID 工厂ID，使用输出参数的形式返回
  * 参    数：DID 设备ID，使用输出参数的形式返回
  * 返 回 值：无
  */
void W25Q64_ReadID(uint8_t *MID, uint16_t *DID)
{
	MySPI_Start();								//SPI起始
	MySPI_SwapByte(W25Q64_JEDEC_ID);			//交换发送读取ID的指令
	*MID = MySPI_SwapByte(W25Q64_DUMMY_BYTE);	//交换接收MID，通过输出参数返回
	*DID = MySPI_SwapByte(W25Q64_DUMMY_BYTE);	//交换接收DID高8位
	*DID <<= 8;									//高8位移到高位
	*DID |= MySPI_SwapByte(W25Q64_DUMMY_BYTE);	//或上交换接收DID的低8位，通过输出参数返回
	MySPI_Stop();								//SPI终止
}

/**
  * 函    数：W25Q64写使能
  * 参    数：无
  * 返 回 值：无
  */
void W25Q64_WriteEnable(void)
{
	MySPI_Start();								//SPI起始
	MySPI_SwapByte(W25Q64_WRITE_ENABLE);		//交换发送写使能的指令
	MySPI_Stop();								//SPI终止
}

/**
  * 函    数：W25Q64等待忙
  * 参    数：无
  * 返 回 值：无
  */
void W25Q64_WaitBusy(void)
{
	uint32_t Timeout;
	MySPI_Start();								//SPI起始
	MySPI_SwapByte(W25Q64_READ_STATUS_REGISTER_1);				//交换发送读状态寄存器1的指令
	Timeout = 100000;							//给定超时计数时间
	while ((MySPI_SwapByte(W25Q64_DUMMY_BYTE) & 0x01) == 0x01)	//循环等待忙标志位
	{
		Timeout --;								//等待时，计数值自减
		if (Timeout == 0)						//自减到0后，等待超时
		{
			/*超时的错误处理代码，可以添加到此处*/
			break;								//跳出等待，不等了
		}
	}
	MySPI_Stop();								//SPI终止
}

/**
  * 函    数：W25Q64页编程
  * 参    数：Address 页编程的起始地址，范围：0x000000~0x7FFFFF
  * 参    数：DataArray	用于写入数据的数组
  * 参    数：Count 要写入数据的数量，范围：0~256
  * 返 回 值：无
  * 注意事项：写入的地址范围不能跨页
  */
void W25Q64_PageProgram(uint32_t Address, uint8_t *DataArray, uint16_t Count)
{
	uint16_t i;
	
	W25Q64_WriteEnable();						//写使能
	
	MySPI_Start();								//SPI起始
	MySPI_SwapByte(W25Q64_PAGE_PROGRAM);		//交换发送页编程的指令
	MySPI_SwapByte(Address >> 16);				//交换发送地址23~16位
	MySPI_SwapByte(Address >> 8);				//交换发送地址15~8位
	MySPI_SwapByte(Address);					//交换发送地址7~0位
	for (i = 0; i < Count; i ++)				//循环Count次
	{
		MySPI_SwapByte(DataArray[i]);			//依次在起始地址后写入数据
	}
	MySPI_Stop();								//SPI终止
	
	W25Q64_WaitBusy();							//等待忙
}

/**
  * 函    数：W25Q64扇区擦除（4KB）
  * 参    数：Address 指定扇区的地址，范围：0x000000~0x7FFFFF
  * 返 回 值：无
  */
void W25Q64_SectorErase(uint32_t Address)
{
	W25Q64_WriteEnable();						//写使能
	
	MySPI_Start();								//SPI起始
	MySPI_SwapByte(W25Q64_SECTOR_ERASE_4KB);	//交换发送扇区擦除的指令
	MySPI_SwapByte(Address >> 16);				//交换发送地址23~16位
	MySPI_SwapByte(Address >> 8);				//交换发送地址15~8位
	MySPI_SwapByte(Address);					//交换发送地址7~0位
	MySPI_Stop();								//SPI终止
	
	W25Q64_WaitBusy();							//等待忙
}

/**
  * 函    数：W25Q64读取数据
  * 参    数：Address 读取数据的起始地址，范围：0x000000~0x7FFFFF
  * 参    数：DataArray 用于接收读取数据的数组，通过输出参数返回
  * 参    数：Count 要读取数据的数量，范围：0~0x800000
  * 返 回 值：无
  */
void W25Q64_ReadData(uint32_t Address, uint8_t *DataArray, uint32_t Count)
{
	uint32_t i;
	MySPI_Start();								//SPI起始
	MySPI_SwapByte(W25Q64_READ_DATA);			//交换发送读取数据的指令
	MySPI_SwapByte(Address >> 16);				//交换发送地址23~16位
	MySPI_SwapByte(Address >> 8);				//交换发送地址15~8位
	MySPI_SwapByte(Address);					//交换发送地址7~0位
	for (i = 0; i < Count; i ++)				//循环Count次
	{
		DataArray[i] = MySPI_SwapByte(W25Q64_DUMMY_BYTE);	//依次在起始地址后读取数据
	}
	MySPI_Stop();								//SPI终止
}

void W25Q64_ClearData()
{
    uint32_t address;
	for (address = 0; address < 0x7FFFFF; address+=4096)
	{
		W25Q64_SectorErase(address);
	}
}

extern QueueHandle_t xSHT30Queue;
extern QueueHandle_t xBMP280Queue;

uint8_t Get_PageData_Cnt(uint8_t *buf)
{
	uint8_t ret = 0;
	for(uint8_t i=0; i<250; i+=10)
	{
		if(buf[i] != 0xFF)
			ret++;
		else
			return ret;
	}
	return ret;
}

void Storge_WriteData(void)
{
	int ret;
	uint8_t page_stocnt;
	uint16_t Sector = 0;
	uint32_t address_index = 0;
	
	uint8_t *buf = ram_malloc(256);

	uint16_t bmp_value;
	struct SHT30 sht30_val;
//37 5 187
	do
	{
		if(address_index >= 4096)
		{
			Sector++;
			address_index = 0;
		}
		W25Q64_ReadData(address_index+Sector*4096, buf, 256);
		page_stocnt = Get_PageData_Cnt(buf);
		if(page_stocnt >= 25)
		{
			ret = 1;
			address_index += 256;
		}
		else 
		{
			ret = 0;
			break;
		}
	} while (ret);

	xQueueReceive(xSHT30Queue, &sht30_val,portMAX_DELAY);
	xQueueReceive(xBMP280Queue, &bmp_value,portMAX_DELAY);
	buf[(page_stocnt)*10] = sht30_val.temperature;
	buf[(page_stocnt)*10+1] = sht30_val.humidity;
	buf[(page_stocnt)*10+2] = bmp_value>>8;
	buf[(page_stocnt)*10+3] = bmp_value&0xFF;
	
	W25Q64_PageProgram(address_index+Sector*4096, buf, 256);
	ram_free(buf);
}

void Storge_ReadData(void)
{
    int ret;
	uint8_t Sector = 0;
	uint32_t address_index = 0;
	uint8_t *buf = ram_malloc(256);
	uint8_t page_stocnt;
	do
	{
		if(address_index >= 4096)
		{
			Sector++;
			address_index = 0;
		}
		W25Q64_ReadData(address_index+Sector*4096, buf, 256);
		page_stocnt = Get_PageData_Cnt(buf);
		if(page_stocnt == 0)
		{
			ret = 0;
			break;
		}
		else if(page_stocnt < 25)
		{
			ret = 0;
			for (size_t i = 0; i < page_stocnt; i++)
			{
				Lora_printf("Cnt: %d\r\n", (address_index+Sector*4096)/256*25+i);
				Lora_printf("Temperature:%d, Humidity:%d\r\n", buf[i*10], buf[i*10+1]);
				Lora_printf("Air_Pressure:%d\r\n", buf[i*10+2]*10+buf[i*10+3]);
				Lora_printf("Latitude=117.508694\r\n");
				Lora_printf("Longitude=36.665682\r\n");
			}
		}
		else 
		{
			ret = 1;
			for (size_t i = 0; i < 25; i++)
			{
				Lora_printf("Cnt: %d\r\n", (address_index+Sector*4096)/256*25+i);
				Lora_printf("Temperature:%d, Humidity:%d\r\n", buf[i*10], buf[i*10+1]);
				Lora_printf("Air_Pressure:%d\r\n", (buf[i*10+2]<<8)+buf[i*10+3]);
				Lora_printf("Latitude=117.508694\r\n");
				Lora_printf("Longitude=36.665682\r\n");
				delay_ms(50);
			}
		}
		delay_ms(50);
		address_index += 256;
	} while (ret);
	ram_free(buf);
}

QueueHandle_t W25Q64_Queue;

void W25Q64_Task(void*param)
{
	uint16_t cnt = 0;
	TickType_t lastWakeTime = xTaskGetTickCount(); //获取当前系统时间
	uint8_t w25q64_order = W25Q64_NO_DATA;
	xTimerStart(xW25Q64_sendtimer, pdMS_TO_TICKS(1000));
    while(1)
    {
		vTaskDelayUntil(&lastWakeTime, pdMS_TO_TICKS(100));
		if(xQueueReceive(W25Q64_Queue, &w25q64_order, 0) == pdPASS)
		{
			switch (w25q64_order)
			{
			case W25Q64_WRITESTO_DATA:
				Lora_printf("Write_Data_Start\r\n");
				Storge_WriteData();
				Lora_printf("Write_Data_End\r\n");
				break;
			case W25Q64_READSTO_DATA:
				Lora_printf("Read_Data_Start\r\n");
				Storge_ReadData();
				Lora_printf("Read_Data_End\r\n");
				break;
			case W25Q64_CLEAR_DATA:
				Lora_printf("Clear_Data_Start\r\n");
				W25Q64_ClearData();
				Lora_printf("Clear_Data_End\r\n");
				break;
			default:
				break;
			}
		}
	}
}



