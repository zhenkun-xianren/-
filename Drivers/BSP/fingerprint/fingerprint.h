#ifndef __FINGERTPRINT_H__
#define __FINGERTPRINT_H__

#include "main.h"

#define CharBuffer1 0x01
#define CharBuffer2 0x02

typedef struct
{
	uint16_t GZ_max;//指纹最大容量
	uint8_t  GZ_level;//安全等级
	uint32_t GZ_addr;
	uint8_t  GZ_size;//通讯数据包大小
	uint8_t  GZ_N;//波特率基数N
}SysPara;

typedef struct  
{
	uint16_t pageID;//指纹ID
	uint16_t mathscore;//匹配得分
}SearchResult;

#define FINGERPRINT_UART USART1
#define RXBUFFERSIZE 100

uint8_t GZ_HandShake(uint32_t *GZ_Addr);
uint8_t GZ_ReadSysPara(SysPara *p);
uint8_t GZ_ValidTempleteNum(uint16_t *ValidN);
void Add_FR(void);
void press_FR(void);
uint8_t GZ_Empty(void);
uint8_t Store_fingerId(void);
void press_FR_Task(void);
extern uint32_t AS608Addr; //默认
extern uint16_t ID; 
extern SearchResult seach;
void Store_Time(uint8_t id);
void Delete_fonger_ID(uint8_t id);

#endif