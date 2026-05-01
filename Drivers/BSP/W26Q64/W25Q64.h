#ifndef __W25Q64_H
#define __W25Q64_H

#include "main.h"

extern uint8_t MID;							//定义用于存放MID号的变量
extern uint16_t DID;							//定义用于存放DID号的变量

#define W25Q64_PAGE 256		//W25Q64片选信号低电平
#define W25Q64_ERASE 4096	//W25Q64片选信号高电平

void W25Q64_ClearData();
void W25Q64_Init(void);
void W25Q64_ReadID(uint8_t *MID, uint16_t *DID);
void W25Q64_PageProgram(uint32_t Address, uint8_t *DataArray, uint16_t Count);
void W25Q64_SectorErase(uint32_t Address);
void W25Q64_ReadData(uint32_t Address, uint8_t *DataArray, uint32_t Count);
void W25Q64_Task(void*param);
void W25Q64_sendtimer_callback(void*param);

typedef enum{
    W25Q64_NO_DATA = 0,
    W25Q64_READSTO_DATA,
    W25Q64_WRITESTO_DATA,
    W25Q64_CLEAR_DATA,
}W25Q64_ORDER;


#endif
